package AirQualityController;

import AlertController.AlertRepository;
import AlertController.PollutionAlertService;
import MonitoringPointController.MonitoringPoint;
import MonitoringPointController.MonitoringPointRepository;
import MonitoringPointController.MonitoringPointService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AirQualityUnitTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-24T02:00:00Z"), OpenMeteoClient.TIME_ZONE);
    private final LocalDateTime time = LocalDateTime.now(clock);
    private final TestApiClient api = new TestApiClient();
    private final AlertRepository alerts = new AlertRepository();
    @TempDir Path directory;
    private MonitoringPointRepository points;
    private AirQualityRepository repository;

    @Test // row 1: parsed current data, cache reuse, manual refresh, history and alerts
    void getCurrentReading_cacheAndManualRefresh_returnsAndPersistsLatestReading() {
        AirQualityController controller = controller();
        api.aqi = 160;
        AirQualityReading first = controller.getCurrentReading("MP001");
        assertAll(() -> assertEquals("MP001", first.pointId()), () -> assertEquals(160, first.usAqi()),
                () -> assertEquals(20, first.pm25()), () -> assertEquals(30, first.pm10()),
                () -> assertEquals(time, first.validTime()), () -> assertFalse(first.cached()));
        assertTrue(controller.getCurrentReading("MP001").cached());
        assertEquals(1, api.currentRequests);
        api.aqi = 193;
        assertEquals(193, controller.refresh("MP001").usAqi());
        assertEquals(2, api.currentRequests);
        assertEquals(List.of(time.minusHours(1), time), controller.getHistory("MP001").stream().map(AirQualityReading::validTime).toList());
        assertEquals(193, new AirQualityRepository(directory.resolve("history.json")).findLatest("MP001").usAqi());
        assertEquals(2, alerts.findAll().size());
        assertEquals("KL", alerts.findAll().get(0).getDistrict());
        AirQualityController later = controllerAt(Clock.offset(clock, Duration.ofMinutes(30)));
        assertFalse(later.getCurrentReading("MP001").cached());
        assertEquals(3, api.currentRequests);
    }

    @Test // row 2: forecasts, cached reuse, stale fallback and expired data rejection
    void getForecast_cacheExpiryAndApiFailure_returnsOnlyUsableFutureReadings() {
        AirQualityController controller = controller();
        List<AirQualityReading> forecast = controller.getForecast("MP001");
        assertEquals(1, forecast.size());
        assertEquals("MP001", forecast.get(0).pointId());
        assertEquals(time.plusHours(2), forecast.get(0).validTime());
        assertTrue(forecast.get(0).isForecast());
        assertFalse(forecast.get(0).cached());
        assertTrue(controller.getForecast("MP001").get(0).cached());
        assertEquals(1, api.forecastRequests);
        assertTrue(controller.getHistory("MP001").isEmpty());
        assertTrue(alerts.findAll().isEmpty());
        api.failForecast = true;
        AirQualityController stale = controllerAt(Clock.offset(clock, Duration.ofMinutes(31)));
        assertEquals(List.of(forecast.get(0).withCached(true)), stale.getForecast("MP001"));
        AirQualityController expired = controllerAt(Clock.offset(clock, Duration.ofHours(3)));
        assertTrue(assertThrows(IllegalStateException.class, () -> expired.getForecast("MP001"))
                .getMessage().contains("No saved forecast"));
        assertEquals(3, api.forecastRequests);
    }

    @Test // row 3: unchanged coordinates reuse cache; changed coordinates invalidate both after restart
    void changedCoordinates_persistedCaches_requeriesCurrentAndForecast() {
        AirQualityController controller = controller();
        controller.getCurrentReading("MP001");
        controller.getForecast("MP001");
        repository.save(new AirQualityReading("MP001", 50, 60, 250, time.minusHours(4), time.minusHours(3)));
        points.save(new MonitoringPoint("MP001", "Renamed", "KL", 3.139, 101.687, true));
        repository = new AirQualityRepository(directory.resolve("history.json"));
        AirQualityController restarted = controllerAt(clock);
        assertTrue(restarted.getCurrentReading("MP001").cached());
        assertTrue(restarted.getForecast("MP001").get(0).cached());
        assertEquals(3, restarted.getHistory("MP001").size());
        assertEquals(1, api.currentRequests);
        assertEquals(1, api.forecastRequests);
        points.save(new MonitoringPoint("MP001", "Delhi", "India", 28.61, 77.21, true));
        repository = new AirQualityRepository(directory.resolve("history.json"));
        AirQualityController moved = controllerAt(clock);
        assertTrue(moved.getHistory("MP001").isEmpty()); // History must resolve coordinates before any API call.
        assertFalse(moved.getCurrentReading("MP001").cached());
        assertFalse(moved.getForecast("MP001").get(0).cached());
        assertEquals(28.61, api.latitude, 0.0001);
        assertEquals(77.21, api.longitude, 0.0001);
        assertEquals(2, api.currentRequests);
        assertEquals(2, api.forecastRequests);
        assertEquals(2, moved.getHistory("MP001").size());
        points.save(new MonitoringPoint("MP001", "Retired Delhi", "India", 28.61, 77.21, false));
        assertEquals(2, moved.getHistory("MP001").size()); // Retirement does not forbid reading saved history.
        assertTrue(java.nio.file.Files.exists(directory.resolve("history.json")));
        repository.useCoordinates("MP001", 3.139, 101.687);
        assertEquals(250, repository.findHistory("MP001").get(0).usAqi()); // Old-location records were retained.
    }

    @Test // row 4: immediate manual recovery, automatic retry suppression and independent request types
    void refresh_networkRecoveryAndAutomaticRetry_restoresLiveDataWithoutRemovingCooldown() {
        AirQualityController controller = controller();
        api.aqi = 160;
        AirQualityReading saved = controller.getCurrentReading("MP001");
        api.failCurrent = true;
        assertEquals(saved.withCached(true), controller.refresh("MP001"));
        assertEquals(2, api.currentRequests);
        assertEquals(1, alerts.findAll().size());

        // Same point, same clock: reconnecting must not require waiting or selecting another district.
        api.failCurrent = false;
        api.aqi = 193;
        AirQualityReading recovered = controller.refresh("MP001");
        assertFalse(recovered.cached());
        assertEquals(193, recovered.usAqi());
        assertEquals(3, api.currentRequests);
        assertEquals(2, alerts.findAll().size());
        assertFalse(controller.getForecast("MP001").get(0).cached());

        AirQualityController stale = controllerAt(Clock.offset(clock, Duration.ofMinutes(31)));
        api.failCurrent = true;
        assertEquals(recovered.withCached(true), stale.getCurrentReading("MP001"));
        assertEquals(recovered.withCached(true), stale.getCurrentReading("MP001"));
        assertEquals(4, api.currentRequests); // Automatic calls still share the failure cooldown.
        api.failCurrent = false;
        api.aqi = 80;
        assertFalse(stale.refresh("MP001").cached());
        assertEquals(5, api.currentRequests);
        api.failCurrent = true;
        assertTrue(stale.getCurrentReading("MP001").cached());
        assertTrue(stale.getCurrentReading("MP001").cached());
        assertEquals(6, api.currentRequests); // A successful manual retry cleared the earlier failure.

        points.save(new MonitoringPoint("MP002", "Other", "PJ", 4, 102, true));
        assertTrue(assertThrows(IllegalStateException.class, () -> stale.getCurrentReading("MP002"))
                .getMessage().contains("No saved reading"));
        assertThrows(IllegalStateException.class, () -> stale.getCurrentReading("MP002"));
        assertEquals(7, api.currentRequests);
        assertThrows(IllegalStateException.class, () -> stale.refresh("MP002"));
        assertEquals(8, api.currentRequests); // Explicit refresh makes a new attempt even while offline.
        api.failForecast = true;
        assertThrows(IllegalStateException.class, () -> stale.getForecast("MP002"));
        assertThrows(IllegalStateException.class, () -> stale.getForecast("MP002"));
        assertEquals(2, api.forecastRequests);
        assertTrue(stale.getHistory("MP002").isEmpty());
        api.failCurrent = false;
        assertFalse(stale.refresh("MP002").cached());
        assertEquals(9, api.currentRequests); // Manual recovery also works when no historical reading existed.
    }

    @Test // row 5: blank IDs, unknown/inactive points and invalid reading values
    void requests_invalidInput_rejectsBeforeApiCalls() {
        AirQualityController controller = controller();
        for (String id : Arrays.asList(null, "", " ", "\t")) {
            assertThrows(IllegalArgumentException.class, () -> controller.getCurrentReading(id));
            assertThrows(IllegalArgumentException.class, () -> controller.getForecast(id));
            assertThrows(IllegalArgumentException.class, () -> controller.refresh(id));
            assertThrows(IllegalArgumentException.class, () -> controller.getHistory(id));
        }
        points.save(new MonitoringPoint("MP001", "Retired", "KL", 3.139, 101.687, false));
        assertThrows(IllegalArgumentException.class, () -> controller.getCurrentReading("MP001"));
        assertThrows(IllegalArgumentException.class, () -> controller.getForecast("MP001"));
        assertThrows(IllegalArgumentException.class, () -> controller.refresh("MP001"));
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.getCurrentReading("missing"));
        assertThrows(IllegalArgumentException.class, () -> new AirQualityReading("MP001", -1, 30, 80, time, time));
        assertThrows(IOException.class, () -> OpenMeteoClient.parseReadings("{bad json", time));
        assertEquals(0, api.currentRequests + api.forecastRequests);
    }

    private AirQualityController controller() {
        points = new MonitoringPointRepository(directory.resolve("points.json"));
        points.save(new MonitoringPoint("MP001", "KL Station", "KL", 3.139, 101.687, true));
        repository = new AirQualityRepository(directory.resolve("history.json"));
        return controllerAt(clock);
    }

    private AirQualityController controllerAt(Clock currentClock) {
        return new AirQualityController(new AirQualityService(api, repository, new PollutionAlertService(alerts),
                new MonitoringPointService(points), currentClock));
    }

    /** Prepared JSON or a deliberate error; never sends a real API request. */
    private class TestApiClient extends OpenMeteoClient {
        int currentRequests;
        int forecastRequests;
        int aqi = 80;
        boolean failCurrent;
        boolean failForecast;
        double latitude;
        double longitude;

        @Override public List<AirQualityReading> fetchAirQuality(double latitude, double longitude) throws IOException {
            currentRequests++;
            this.latitude = latitude;
            this.longitude = longitude;
            if (failCurrent) throw new IOException("API unavailable");
            return OpenMeteoClient.parseReadings(response(), time).stream().filter(reading -> !reading.isForecast()).toList();
        }

        @Override public List<AirQualityReading> fetchForecast(double latitude, double longitude) throws IOException {
            forecastRequests++;
            this.latitude = latitude;
            this.longitude = longitude;
            if (failForecast) throw new IOException("API unavailable");
            return OpenMeteoClient.parseReadings(response(), time).stream().filter(AirQualityReading::isForecast).toList();
        }

        private String response() {
            return """
                    {"hourly":{"time":["2026-11-24T12:00","2026-11-24T09:00","2026-11-24T10:00"],
                     "pm2_5":[25,15,20],"pm10":[35,25,30],"us_aqi":[90,70,%d]}}
                    """.formatted(aqi);
        }
    }
}
