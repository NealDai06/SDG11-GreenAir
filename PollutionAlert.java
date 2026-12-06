package AlertController;

import java.time.LocalDateTime;
import java.util.UUID;

public class PollutionAlert {
    private final String alertId;
    private final String district;
    private final String message;
    private final LocalDateTime timestamp;
    private final String severity;

    public PollutionAlert(String district, String message, String severity) {
        this(UUID.randomUUID().toString(), district, message, LocalDateTime.now(), severity);
    }

    /** Restores saved metadata without generating a new identity or publication time. */
    PollutionAlert(String alertId, String district, String message, LocalDateTime timestamp, String severity) {
        this.alertId = alertId;
        this.district = district;
        this.message = message;
        this.severity = severity;
        this.timestamp = timestamp;
    }

    public String getAlertId() { return alertId; }
    public String getDistrict() { return district; }
    public String getMessage() { return message; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public String getSeverity() { return severity; }
    @Override public String toString() {
        return district + " | " + severity + " | " + message;
    }
}

