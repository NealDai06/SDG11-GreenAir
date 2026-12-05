package AlertController;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Run separately: two independent repository instances do not merge concurrent histories. */
class AlertPersistenceLimitationTest {
    @TempDir Path directory;

    @Test
    void save_twoIndependentRepositories_preservesBothHistories() {
        Path file = directory.resolve("alerts.json");
        AlertRepository first = new AlertRepository(file);
        AlertRepository second = new AlertRepository(file);
        new PollutionAlertService(first).checkThreshold("KL", 101);
        new PollutionAlertService(second).checkThreshold("PJ", 101);
        assertEquals(2, new AlertRepository(file).findAll().size(),
                "Two independent writers should merge history; currently the last snapshot replaces the first");
    }
}
