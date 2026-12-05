package AlertController;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Run separately: deliberately demonstrates that alert history is not durable. */
class AlertPersistenceLimitationTest {
    @Test
    void findAll_newRepository_retainsPublishedAlerts() {
        AlertRepository original = new AlertRepository();
        new PollutionAlertService(original).checkThreshold("KL", 101);
        assertEquals(1, original.findAll().size());
        AlertRepository reopened = new AlertRepository();
        assertEquals(1, reopened.findAll().size(), "Desired persistence: a new repository should retain the alert");
    }
}
