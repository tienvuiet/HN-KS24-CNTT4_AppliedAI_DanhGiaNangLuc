package vn.rikkei.helpdesk.ticket;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.helpdesk.common.BadRequestException;
import vn.rikkei.helpdesk.common.BusinessException;
import vn.rikkei.helpdesk.common.PageResponse;
import vn.rikkei.helpdesk.common.ResourceNotFoundException;

@Service
@Transactional
public class TicketService {

    /** Các bước chuyển trạng thái được phép. */
    static final Map<String, List<String>> CHUYEN = Map.of(
            "OPEN", List.of("IN_PROGRESS"),
            "IN_PROGRESS", List.of("RESOLVED"),
            "RESOLVED", List.of("CLOSED", "IN_PROGRESS"),
            "CLOSED", List.of());

    private static final Map<String, Long> SLA_HOURS = Map.of(
            "URGENT", 4L,
            "HIGH", 24L,
            "MEDIUM", 72L,
            "LOW", 168L);

    private static final Set<String> STATUSES = Set.of("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED");
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");

    private final TicketRepository ticketRepository;

    public TicketService(TicketRepository ticketRepository) {
        this.ticketRepository = ticketRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<TicketResponse> search(String status, String priority, int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new BadRequestException("page phải >= 0, size từ 1 đến 50");
        }
        status = normalizeFilter(status, STATUSES, "status");
        priority = normalizeFilter(priority, PRIORITIES, "priority");
        PageRequest p = PageRequest.of(page, size,
                Sort.by("createdAt").descending().and(Sort.by("id").descending()));
        return PageResponse.from(ticketRepository.search(status, priority, p).map(TicketResponse::from));
    }

    @Transactional(readOnly = true)
    public TicketResponse getById(Long id) {
        return TicketResponse.from(tim(id));
    }

    public TicketResponse create(CreateTicketRequest req) {
        Ticket t = new Ticket();
        t.setCustomerEmail(req.customerEmail().trim().toLowerCase(Locale.ROOT));
        t.setSubject(req.subject().trim());
        t.setBody(req.body().trim());
        t.setPriority(req.priority() == null ? "MEDIUM" : req.priority());
        t.setStatus("OPEN");
        t.setCreatedAt(LocalDateTime.now().withNano(0));
        return TicketResponse.from(ticketRepository.save(t));
    }

    public TicketResponse changeStatus(Long id, String moi) {
        Ticket t = tim(id);
        if (!CHUYEN.get(t.getStatus()).contains(moi)) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_TRANSITION",
                    "Không chuyển được từ " + t.getStatus() + " sang " + moi);
        }
        t.setStatus(moi);
        if (moi.equals("RESOLVED")) {
            t.setResolvedAt(LocalDateTime.now().withNano(0));
        }
        if (moi.equals("IN_PROGRESS")) {
            t.setResolvedAt(null);
        }
        return TicketResponse.from(t);
    }

    public TicketResponse assign(Long id, String assignee) {
        Ticket t = tim(id);
        if (!List.of("OPEN", "IN_PROGRESS").contains(t.getStatus())) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Chỉ có thể phân công yêu cầu đang OPEN hoặc IN_PROGRESS");
        }
        t.setAssignee(assignee.trim().toLowerCase(Locale.ROOT));
        if (t.getStatus().equals("OPEN")) {
            t.setStatus("IN_PROGRESS");
        }
        return TicketResponse.from(t);
    }

    @Transactional(readOnly = true)
    public List<SlaBreachResponse> findSlaBreaches() {
        LocalDateTime now = LocalDateTime.now();
        return ticketRepository.findByStatusIn(List.of("OPEN", "IN_PROGRESS")).stream()
                .map(t -> toSlaBreach(t, now))
                .filter(item -> item.hoursOpen() > item.slaHours())
                .sorted(Comparator.comparingLong(SlaBreachResponse::overdueHours).reversed()
                        .thenComparing(SlaBreachResponse::id))
                .toList();
    }

    @Transactional(readOnly = true)
    public TicketStatsResponse stats() {
        Map<String, Long> byStatus = counters("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED");
        Map<String, Long> byPriority = counters("LOW", "MEDIUM", "HIGH", "URGENT");
        List<Ticket> tickets = ticketRepository.findAll();
        tickets.forEach(t -> {
            byStatus.computeIfPresent(t.getStatus(), (key, value) -> value + 1);
            byPriority.computeIfPresent(t.getPriority(), (key, value) -> value + 1);
        });
        return new TicketStatsResponse(tickets.size(), byStatus, byPriority);
    }

    private SlaBreachResponse toSlaBreach(Ticket ticket, LocalDateTime now) {
        long hoursOpen = ChronoUnit.HOURS.between(ticket.getCreatedAt(), now);
        long slaHours = SLA_HOURS.getOrDefault(ticket.getPriority(), Long.MAX_VALUE);
        return new SlaBreachResponse(ticket.getId(), ticket.getSubject(), ticket.getPriority(), ticket.getStatus(),
                ticket.getCreatedAt(), hoursOpen, slaHours);
    }

    private Map<String, Long> counters(String... keys) {
        Map<String, Long> counters = new LinkedHashMap<>();
        for (String key : keys) {
            counters.put(key, 0L);
        }
        return counters;
    }

    private String normalizeFilter(String value, Set<String> allowed, String parameterName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new BadRequestException(parameterName + " không hợp lệ");
        }
        return normalized;
    }

    Ticket tim(Long id) {
        return ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu hỗ trợ id=" + id));
    }
}
