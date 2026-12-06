package AlertController;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AlertUnitTest {
    private final AlertRepository repository = new AlertRepository();
    private final PollutionAlertService service = new PollutionAlertService(repository);
    private final AlertController controller = new AlertController(service);

    @Test // row 1: threshold comparison, custom threshold and all severity boundaries
    void checkAirQuality_thresholdAndSeverityBoundaries_createsCorrectAlerts() {
        controller.checkAirQuality("KL", 0);
        controller.checkAirQuality("KL", 100);
        assertTrue(controller.getOfficerAlerts().isEmpty());
        controller.setAlertThreshold(0);
        int[] values = {1, 50, 51, 100, 101, 150, 151, 200, 201, 300, 301, 500};
        String[] expected = {"Good", "Good", "Moderate", "Moderate", "Unhealthy for Sensitive Groups",
                "Unhealthy for Sensitive Groups", "Unhealthy", "Unhealthy", "Very Unhealthy", "Very Unhealthy", "Hazardous", "Hazardous"};
        for (int i = 0; i < values.length; i++) {
            controller.checkAirQuality("KL", values[i]);
            assertEquals(expected[i], controller.getOfficerAlerts().get(i).getSeverity(), "AQI " + values[i]);
        }
        controller.setAlertThreshold(500);
        controller.checkAirQuality("KL", 500);
        assertEquals(values.length, controller.getOfficerAlerts().size());
    }

    @Test // row 2: subscriptions, resident filtering, history and unsubscription
    void getResidentAlerts_subscriptions_filterHistoryAndCanBeRemoved() {
        ResidentAlertObserver resident = new ResidentAlertObserver("alice", Arrays.asList(" kl ", "PJ", null, " "));
        controller.registerObserver(resident);
        controller.checkAirQuality("KL", 160);
        controller.checkAirQuality("PJ", 170);
        controller.checkAirQuality("Other", 180);
        assertEquals(List.of("KL", "PJ"), controller.getResidentAlerts("alice").stream().map(PollutionAlert::getDistrict).toList());
        assertEquals(controller.getResidentAlerts("alice"), controller.getHistory("alice"));
        assertTrue(controller.getResidentAlerts("unknown").isEmpty());
        assertEquals(3, controller.getOfficerAlerts().size());
        assertEquals("alice", resident.getUsername());
        assertTrue(resident.subscribesTo(" KL "));
        assertFalse(resident.subscribesTo(null));
        controller.removeObserver(resident);
        assertTrue(controller.getResidentAlerts("alice").isEmpty());
        assertEquals(3, controller.getOfficerAlerts().size());
    }

    @Test // row 3: duplicate registration, notifications and observer removal
    void registerObserver_duplicateThenRemoved_notifiesOnceThenStops() {
        List<PollutionAlert> received = new ArrayList<>();
        AlertObserver observer = received::add;
        controller.registerObserver(observer);
        controller.registerObserver(observer);
        controller.checkAirQuality("KL", 160);
        assertEquals(1, received.size());
        assertEquals(controller.getOfficerAlerts(), received);
        controller.removeObserver(observer);
        controller.checkAirQuality("KL", 170);
        assertEquals(1, received.size());
        assertEquals(2, controller.getOfficerAlerts().size());
        OfficerAlertObserver officer = new OfficerAlertObserver("officer");
        controller.registerObserver(officer);
        assertEquals("officer", officer.getUsername());
        controller.removeObserver(officer);
    }

    @Test // row 4: bad threshold, district, AQI and observer must not create alerts
    void checkAirQuality_invalidInputs_rejectsWithoutSaving() {
        assertThrows(IllegalArgumentException.class, () -> controller.setAlertThreshold(-1));
        assertThrows(IllegalArgumentException.class, () -> controller.setAlertThreshold(501));
        for (String district : Arrays.asList(null, "", " \t")) {
            assertThrows(IllegalArgumentException.class, () -> controller.checkAirQuality(district, 160));
        }
        assertThrows(IllegalArgumentException.class, () -> controller.checkAirQuality("KL", -1));
        assertThrows(IllegalArgumentException.class, () -> controller.checkAirQuality("KL", 501));
        assertThrows(NullPointerException.class, () -> controller.registerObserver(null));
        assertTrue(repository.findAll().isEmpty());
    }

    @Test // row 5: alert metadata, direct publication and read-only repository snapshots
    void publishAlert_validAlert_preservesDetailsAndNotifiesObservers() {
        List<PollutionAlert> received = new ArrayList<>();
        controller.registerObserver(received::add);
        List<PollutionAlert> before = controller.getOfficerAlerts();
        PollutionAlert alert = new PollutionAlert("KL", "Smoke", "Unhealthy");
        service.publishAlert(alert);
        assertSame(alert, controller.getOfficerAlerts().get(0));
        assertEquals(List.of(alert), received);
        assertAll(() -> assertEquals("KL", alert.getDistrict()), () -> assertEquals("Smoke", alert.getMessage()),
                () -> assertEquals("Unhealthy", alert.getSeverity()), () -> assertFalse(alert.getAlertId().isBlank()),
                () -> assertNotNull(alert.getTimestamp()), () -> assertEquals("KL | Unhealthy | Smoke", alert.toString()));
        assertTrue(before.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> controller.getOfficerAlerts().clear());
        assertThrows(UnsupportedOperationException.class, () -> repository.findByUsername("alice"));
    }
}
