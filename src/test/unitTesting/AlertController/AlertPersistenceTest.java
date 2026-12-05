package AlertController;

import AirQualityController.AirQualityJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class AlertPersistenceTest {
    @TempDir Path directory;

    @Test
    void save_reopenedRepository_preservesAllFieldsAndPublicationOrder() throws Exception {
        Path file = directory.resolve("nested/alerts.json");
        AlertRepository original = new AlertRepository(file);
        assertTrue(original.findAll().isEmpty());
        assertFalse(Files.exists(file));
        PollutionAlert first = new PollutionAlert("吉隆坡", "Smoke \"near\" park\nC:\\data\t", "Unhealthy");
        PollutionAlert second = new PollutionAlert("PJ", "AQI 101", "Unhealthy for Sensitive Groups");
        original.save(first);
        new AlertRepository(file).save(second);
        List<PollutionAlert> restored = new AlertRepository(file).findAll();
        assertEquals(2, AirQualityJson.array(AirQualityJson.parse(Files.readString(file))).size());
        assertEquals(2, restored.size());
        assertAlertEquals(first, restored.get(0));
        assertAlertEquals(second, restored.get(1));
    }

    @Test
    void findAll_loadedHistory_returnsReadOnlySnapshot() {
        Path file = directory.resolve("alerts.json");
        AlertRepository repository = new AlertRepository(file);
        repository.save(new PollutionAlert("KL", "First", "Unhealthy"));
        AlertRepository reopened = new AlertRepository(file);
        List<PollutionAlert> snapshot = reopened.findAll();
        reopened.save(new PollutionAlert("PJ", "Second", "Unhealthy"));
        assertEquals(1, snapshot.size());
        assertEquals(2, reopened.findAll().size());
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
    }

    @Test
    void getResidentAlerts_reopenedHistory_keepsFilteringAndDoesNotReplayNotifications() {
        Path file = directory.resolve("alerts.json");
        PollutionAlertService original = new PollutionAlertService(new AlertRepository(file));
        original.checkThreshold("KL", 101);
        original.checkThreshold("PJ", 160);
        PollutionAlertService reopened = new PollutionAlertService(new AlertRepository(file));
        List<PollutionAlert> notified = new ArrayList<>();
        reopened.addObserver(notified::add);
        reopened.addObserver(new ResidentAlertObserver("alice", List.of("KL")));
        assertEquals(2, reopened.getOfficerAlerts().size());
        assertEquals(List.of("KL"), reopened.getResidentAlerts("alice").stream().map(PollutionAlert::getDistrict).toList());
        reopened.checkThreshold("KL", 100);
        assertTrue(notified.isEmpty());
        reopened.checkThreshold("KL", 101);
        assertEquals(1, notified.size());
        assertEquals(3, new AlertRepository(file).findAll().size());
    }

    @Test
    void save_noFileConstructor_preservesIsolatedInMemoryMode() {
        AlertRepository repository = new AlertRepository();
        repository.save(new PollutionAlert("KL", "Smoke", "Unhealthy"));
        assertEquals(1, repository.findAll().size());
        assertTrue(new AlertRepository().findAll().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"not JSON", "{}", "[{}]", "[null]",
            "[{\"alertId\":\"a\",\"district\":\"KL\",\"message\":\"Smoke\",\"timestamp\":\"bad date\",\"severity\":\"Unhealthy\"}]"})
    void load_invalidFile_rejectsWithoutOverwriting(String invalid) throws Exception {
        Path file = directory.resolve("alerts.json");
        Files.writeString(file, invalid);
        assertThrows(IllegalStateException.class, () -> new AlertRepository(file));
        assertEquals(invalid, Files.readString(file));
    }

    @Test
    void load_unreadablePath_reportsStorageError() {
        assertThrows(UncheckedIOException.class, () -> new AlertRepository(directory));
    }

    @Test
    void save_failedWrite_rollsBackAndDoesNotNotifyOrLeaveTemporaryFiles() throws Exception {
        Path parent = directory.resolve("blocked");
        AlertRepository repository = new AlertRepository(parent.resolve("alerts.json"));
        Files.writeString(parent, "Keep this file");
        PollutionAlertService service = new PollutionAlertService(repository);
        List<PollutionAlert> notified = new ArrayList<>();
        service.addObserver(notified::add);
        assertThrows(UncheckedIOException.class, () -> service.checkThreshold("KL", 101));
        assertTrue(repository.findAll().isEmpty());
        assertTrue(notified.isEmpty());
        assertEquals("Keep this file", Files.readString(parent));
        try (var files = Files.list(directory)) { assertEquals(List.of(parent), files.toList()); }
    }

    @Test
    void save_failedReplacement_retainsPreviousHistoryAndCleansTemporaryFile() throws Exception {
        Path file = directory.resolve("alerts.json");
        AlertRepository repository = new AlertRepository(file);
        PollutionAlert first = new PollutionAlert("KL", "First", "Unhealthy");
        repository.save(first);
        // A directory at the destination forces replacement to fail on every platform.
        Path backup = directory.resolve("previous.json");
        Files.move(file, backup);
        Files.createDirectory(file);
        Files.writeString(file.resolve("blocker"), "Keep");
        assertThrows(UncheckedIOException.class,
                () -> repository.save(new PollutionAlert("PJ", "Second", "Unhealthy")));
        assertEquals(List.of(first), repository.findAll());
        assertAlertEquals(first, new AlertRepository(backup).findAll().get(0));
        try (var files = Files.list(directory)) { assertEquals(2, files.count()); }
    }

    @Test
    void save_concurrentCallsOnSharedRepository_preservesEveryAlert() throws Exception {
        Path file = directory.resolve("alerts.json");
        AlertRepository repository = new AlertRepository(file);
        var pool = Executors.newFixedThreadPool(4);
        List<java.util.concurrent.Future<?>> writes = new ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) {
                String message = "Alert " + i;
                writes.add(pool.submit(() -> repository.save(new PollutionAlert("KL", message, "Unhealthy"))));
            }
            for (var write : writes) write.get(10, TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        List<PollutionAlert> restored = new AlertRepository(file).findAll();
        assertEquals(20, restored.size());
        assertEquals(20, restored.stream().map(PollutionAlert::getMessage).distinct().count());
    }

    private static void assertAlertEquals(PollutionAlert expected, PollutionAlert actual) {
        assertAll(() -> assertEquals(expected.getAlertId(), actual.getAlertId()),
                () -> assertEquals(expected.getDistrict(), actual.getDistrict()),
                () -> assertEquals(expected.getMessage(), actual.getMessage()),
                () -> assertEquals(expected.getTimestamp(), actual.getTimestamp()),
                () -> assertEquals(expected.getSeverity(), actual.getSeverity()));
    }
}
