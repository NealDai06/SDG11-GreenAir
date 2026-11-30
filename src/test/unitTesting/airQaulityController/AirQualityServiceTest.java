package AirQualityController;

import AlertController.PollutionAlertService;
import AlertController.AlertRepository;
import MonitoringPointController.MonitoringPoint;
import MonitoringPointController.MonitoringPointRepository;
import MonitoringPointController.MonitoringPointService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static AirQualityController.StubHttpClient.CLOCK;
import static AirQualityController.StubHttpClient.FETCHED_AT;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AirQualityServiceTest {
    private static final String POINT_ID = "MP001";
    private final StubHttpClient http = new StubHttpClient();
    private final AlertRepository alerts = new AlertRepository();
    private final PollutionAlertService alertService = new PollutionAlertService(alerts);

    @TempDir
    Path directory;

    private Path historyFile;
    private AirQualityRepository repository;
    private MonitoringPointService monitoringPointService;
    private AirQualityController controller;

    @BeforeEach
    void openService() {
        historyFile = directory.resolve("air_history.json");
        repository = new AirQualityRepository(historyFile);
        MonitoringPointRepository points = new MonitoringPointRepository(directory.resolve("monitoring_points.json"));
        points.save(new MonitoringPoint(POINT_ID, "Kuala Lumpur Station", "Kuala Lumpur", 3.139, 101.6869, true));
        monitoringPointService = new MonitoringPointService(points);
        controller = controllerAt(CLOCK);
    }

    @Test
    void getCurrentReading_firstQuery_persistsReadingAndChecksThreshold() {
        AirQualityReading current = controller.getCurrentReading(POINT_ID);
        assertAll(
                () -> assertEquals(POINT_ID, current.pointId()),
                () -> assertEquals(79, current.usAqi()),
                () -> assertFalse(current.cached()),
                () -> assertEquals(1, http.requestCount),
                () -> assertEquals(current, new AirQualityRepository(historyFile).findLatest(POINT_ID)),
                () -> assertTrue(alerts.findAll().isEmpty()));
    }

    @Test
    void getCurrentReading_recentStoredReading_reusesCacheWithoutRequest() {
        AirQualityReading stored = saveCurrentReading();
        AirQualityReading current = controller.getCurrentReading(POINT_ID);
        assertAll(
                () -> assertEquals(stored.withCached(true), current),
                () -> assertEquals(0, http.requestCount),
                () -> assertTrue(alerts.findAll().isEmpty()));
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 500})
    void refresh_apiErrorWithStoredReading_returnsCacheWithoutNewAlert(int status) {
        AirQualityReading stored = saveCurrentReading();
        http.status = status;

        assertEquals(stored.withCached(true), controller.refresh(POINT_ID));
        assertAll(
                () -> assertEquals(1, http.requestCount),
                () -> assertTrue(alerts.findAll().isEmpty()));
    }

    @Test
    void refresh_timeoutWithoutStoredReading_reportsDataUnavailable() {
        http.failure = new HttpTimeoutException("simulated timeout");

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> controller.refresh(POINT_ID));
        assertAll(
                () -> assertTrue(error.getMessage().contains("did not respond in time")),
                () -> assertTrue(error.getMessage().contains("No saved reading")));
    }

    @Test
    void getForecast_firstQuery_fetchesAndPersistsForecastWithoutCheckingThreshold() {
        List<AirQualityReading> forecast = controller.getForecast(POINT_ID);
        assertAll(
                () -> assertEquals(List.of(77), forecast.stream().map(AirQualityReading::usAqi).toList()),
                () -> assertTrue(http.lastRequest.uri().getQuery().contains("forecast_hours=49")),
                () -> assertEquals(forecast, new AirQualityRepository(historyFile).findForecast(POINT_ID, FETCHED_AT)),
                () -> assertTrue(controller.getHistory(POINT_ID).isEmpty()),
                () -> assertTrue(alerts.findAll().isEmpty()));
    }

    @Test
    void getForecast_temporarilyUnavailable_usesStaleButStillFutureForecast() {
        AirQualityReading original = controller.getForecast(POINT_ID).get(0);
        http.status = 500;
        AirQualityController later = controllerAt(Clock.offset(CLOCK, Duration.ofMinutes(31)));

        assertEquals(List.of(original.withCached(true)), later.getForecast(POINT_ID));
        assertEquals(2, http.requestCount);
    }

    @Test
    void getForecast_apiErrorAndExpiredForecast_reportsNoSavedForecast() {
        controller.getForecast(POINT_ID);
        http.status = 500;
        AirQualityController later = controllerAt(Clock.offset(CLOCK, Duration.ofMinutes(40)));

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> later.getForecast(POINT_ID));
        assertTrue(error.getMessage().contains("No saved forecast"));
    }

    @Test
    void getCurrentReading_repeatedFailureWithStaleHistory_waitsBeforeRetryingApi() {
        saveCurrentReading();
        http.status = 500;
        AirQualityController later = controllerAt(Clock.offset(CLOCK, Duration.ofMinutes(40)));

        assertTrue(later.getCurrentReading(POINT_ID).cached());
        assertTrue(later.getCurrentReading(POINT_ID).cached());
        assertEquals(1, http.requestCount);
    }

    private AirQualityController controllerAt(Clock clock) {
        OpenMeteoClient client = new OpenMeteoClient(http, clock);
        AirQualityService service = new AirQualityService(client, repository, alertService, monitoringPointService, clock);
        return new AirQualityController(service);
    }

    @Test
    void refresh_highAqi_usesDistrictFromLocalMonitoringListForAlert() {
        http.body = StubHttpClient.READINGS.replace("\"us_aqi\": 79", "\"us_aqi\": 160");
        assertEquals(160, controller.refresh(POINT_ID).usAqi());
        assertEquals(1, alerts.findAll().size());
        assertEquals("Kuala Lumpur", alerts.findAll().get(0).getDistrict());
    }

    @Test
    void getCurrentReading_inactivePointWithFreshHistory_rejectsRetiredPoint() {
        saveCurrentReading();
        monitoringPointService.setActive(POINT_ID, false);
        assertThrows(IllegalArgumentException.class, () -> controller.getCurrentReading(POINT_ID));
        assertEquals(0, http.requestCount);
    }

    private AirQualityReading saveCurrentReading() {
        repository.useCoordinates(POINT_ID, 3.139, 101.6869);
        AirQualityReading reading = new AirQualityReading(POINT_ID, 14.5, 25.2, 65,
                FETCHED_AT.minusMinutes(20), FETCHED_AT.minusMinutes(10));
        repository.save(reading);
        return reading;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void changedCoordinates_invalidateBothCachesIncludingAfterRestart(boolean restart) {
        controller.getCurrentReading(POINT_ID);
        controller.getForecast(POINT_ID);
        assertEquals(2, http.requestCount);
        monitoringPointService.save(POINT_ID, "Delhi", "India", 28.616273, 77.210355, true);
        if (restart) {
            repository = new AirQualityRepository(historyFile);
            controller = controllerAt(CLOCK);
        }
        assertFalse(controller.getCurrentReading(POINT_ID).cached());
        assertFalse(controller.getForecast(POINT_ID).get(0).cached());
        assertEquals(4, http.requestCount);
        assertTrue(http.lastRequest.uri().getQuery().contains("latitude=28.616273&longitude=77.210355"));
        assertTrue(controller.getCurrentReading(POINT_ID).cached());
        controller.getForecast(POINT_ID);
        assertEquals(4, http.requestCount);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void changingEitherCoordinate_excludesOldDataEvenWhenApiFails(boolean latitude) {
        controller.getCurrentReading(POINT_ID);
        controller.getForecast(POINT_ID);
        monitoringPointService.save(POINT_ID, "Changed", "Kuala Lumpur",
                latitude ? 28.6 : 3.139, latitude ? 101.6869 : 77.2, true);
        http.status = 500;
        assertThrows(IllegalStateException.class, () -> controller.getCurrentReading(POINT_ID));
        assertThrows(IllegalStateException.class, () -> controller.getForecast(POINT_ID));
        assertTrue(controller.getHistory(POINT_ID).isEmpty()); // Old-coordinate records are retained on disk, not returned for this location.
        assertEquals(4, http.requestCount);
    }

    @Test
    void unchangedCoordinatesAfterRestart_reuseBothCaches() {
        controller.getCurrentReading(POINT_ID);
        controller.getForecast(POINT_ID);
        repository = new AirQualityRepository(historyFile);
        controller = controllerAt(CLOCK);
        monitoringPointService.save(POINT_ID, "Renamed", "Kuala Lumpur", 3.139, 101.6869, true);
        assertTrue(controller.getCurrentReading(POINT_ID).cached());
        assertTrue(controller.getForecast(POINT_ID).get(0).cached());
        assertEquals(2, http.requestCount);
    }

    @Test
    void explicitRefresh_bypassesFreshCache() {
        controller.getCurrentReading(POINT_ID);
        http.body = StubHttpClient.READINGS.replace("\"us_aqi\": 79", "\"us_aqi\": 193");
        assertEquals(79, controller.getCurrentReading(POINT_ID).usAqi());
        assertEquals(193, controller.refresh(POINT_ID).usAqi());
        assertEquals(2, http.requestCount);
    }

    @Test
    void explicitRefresh_afterNetworkRecoversWithinCooldown_retriesSamePoint() {
        AirQualityReading first = controller.refresh(POINT_ID);
        http.status = 500;
        assertEquals(first.withCached(true), controller.refresh(POINT_ID));
        assertEquals(2, http.requestCount);

        http.status = 200;
        http.body = StubHttpClient.READINGS.replace("\"us_aqi\": 79", "\"us_aqi\": 55");
        AirQualityReading recovered = controller.refresh(POINT_ID);
        assertFalse(recovered.cached());
        assertEquals(55, recovered.usAqi());
        assertEquals(3, http.requestCount);
        assertEquals(recovered, new AirQualityRepository(historyFile).findLatest(POINT_ID));
    }

    @Test
    void legacyCacheWithoutCoordinates_refetchesRatherThanAssumingLocation() {
        repository.save(new AirQualityReading(POINT_ID, 14.5, 25.2, 65,
                FETCHED_AT.minusMinutes(20), FETCHED_AT.minusMinutes(10)));
        assertFalse(controller.getCurrentReading(POINT_ID).cached());
        assertEquals(1, http.requestCount);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failedRequest_doesNotBlockTheOtherRequestType(boolean forecastFails) {
        http.status = 500;
        if (forecastFails) assertThrows(IllegalStateException.class, () -> controller.getForecast(POINT_ID));
        else assertThrows(IllegalStateException.class, () -> controller.getCurrentReading(POINT_ID));
        http.status = 200;
        if (forecastFails) assertFalse(controller.getCurrentReading(POINT_ID).cached());
        else assertFalse(controller.getForecast(POINT_ID).get(0).cached());
        assertEquals(2, http.requestCount);
    }

    @Test
    void changedCoordinates_allowBothRequestsDuringPreviousFailureCooldown() {
        http.status = 500;
        assertThrows(IllegalStateException.class, () -> controller.getCurrentReading(POINT_ID));
        assertThrows(IllegalStateException.class, () -> controller.getForecast(POINT_ID));
        monitoringPointService.save(POINT_ID, "Delhi", "India", 28.616273, 77.210355, true);
        http.status = 200;
        assertFalse(controller.getCurrentReading(POINT_ID).cached());
        assertFalse(controller.getForecast(POINT_ID).get(0).cached());
        assertEquals(4, http.requestCount);
        assertTrue(http.lastRequest.uri().getQuery().contains("latitude=28.616273&longitude=77.210355"));
    }

    @Test
    void failedRequest_doesNotBlockAnotherMonitoringPoint() {
        MonitoringPoint other = monitoringPointService.save("", "Other Station", "Other District", 3.2, 101.7, true);
        http.status = 500;
        assertThrows(IllegalStateException.class, () -> controller.getCurrentReading(POINT_ID));
        http.status = 200;
        assertFalse(controller.getCurrentReading(other.id()).cached());
        assertEquals(2, http.requestCount);
    }
}
