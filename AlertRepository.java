package AlertController;

import AirQualityController.AirQualityJson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Local alert history; use one repository instance per file in this desktop app. */
public class AlertRepository {
    private final Path file;
    private final List<PollutionAlert> alerts = new ArrayList<>();

    /** Keeps the original in-memory behaviour for isolated tests and demos. */
    public AlertRepository() { file = null; }

    /** Loads existing history from the given JSON file; a missing file starts empty. */
    public AlertRepository(Path path) {
        file = Objects.requireNonNull(path).toAbsolutePath().normalize();
        load();
    }

    /** Saves the alert before observers are notified; a failed write is rolled back in memory. */
    public synchronized void save(PollutionAlert alert) {
        alerts.add(Objects.requireNonNull(alert));
        try { persist(); }
        catch (RuntimeException ex) {
            alerts.remove(alerts.size() - 1);
            throw ex;
        }
    }

    /** Returns a read-only snapshot in publication order. */
    public synchronized List<PollutionAlert> findAll() {
        return Collections.unmodifiableList(new ArrayList<>(alerts));
    }

    private void persist() {
        if (file == null) return;
        String json = alerts.stream().map(AlertRepository::encode)
                .collect(Collectors.joining(",\n", "[\n", "\n]\n"));
        Path temporary = null;
        try {
            Files.createDirectories(file.getParent());
            temporary = Files.createTempFile(file.getParent(), "alerts-", ".tmp");
            Files.writeString(temporary, json);
            replaceFile(temporary);
        } catch (IOException e) {
            if (temporary != null) cleanUp(temporary, e);
            throw new UncheckedIOException("Could not save the local alert history.", e);
        }
    }

    private void replaceFile(Path temporary) throws IOException {
        try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void cleanUp(Path temporary, IOException error) {
        try { Files.deleteIfExists(temporary); }
        catch (IOException cleanupError) { error.addSuppressed(cleanupError); }
    }

    private void load() {
        if (!Files.exists(file)) return;
        try {
            for (Object value : AirQualityJson.array(AirQualityJson.parse(Files.readString(file)))) {
                Map<?, ?> row = AirQualityJson.object(value);
                alerts.add(new PollutionAlert(text(row, "alertId"), text(row, "district"), text(row, "message"),
                        LocalDateTime.parse(text(row, "timestamp")), text(row, "severity")));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the local alert history.", e);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new IllegalStateException("The local alert history file is invalid.", e);
        }
    }

    private static String text(Map<?, ?> row, String key) {
        return AirQualityJson.string(row.get(key));
    }

    private static String encode(PollutionAlert alert) {
        return "  {\"alertId\": " + AirQualityJson.quote(alert.getAlertId())
                + ", \"district\": " + AirQualityJson.quote(alert.getDistrict())
                + ", \"message\": " + AirQualityJson.quote(alert.getMessage())
                + ", \"timestamp\": " + AirQualityJson.quote(alert.getTimestamp().toString())
                + ", \"severity\": " + AirQualityJson.quote(alert.getSeverity()) + "}";
    }

    // User-specific filtering requires the user's subscribed districts.
    public List<PollutionAlert> findByUsername(String username) {
        throw new UnsupportedOperationException(
                "Provide user subscriptions via the service before filtering");
    }
}
