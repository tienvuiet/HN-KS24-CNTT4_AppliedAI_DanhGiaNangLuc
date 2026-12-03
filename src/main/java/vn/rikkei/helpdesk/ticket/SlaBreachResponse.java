package vn.rikkei.helpdesk.ticket;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.LocalDateTime;

public record SlaBreachResponse(Long id, String subject, String priority, String status,
                                LocalDateTime createdAt, long hoursOpen, long slaHours) {

    @JsonIgnore
    public long overdueHours() {
        return hoursOpen - slaHours;
    }
}