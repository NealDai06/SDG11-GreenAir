package RecommendationController;

import AirQualityController.AirQualityReading;
import AirQualityController.AirQualityRepository;
import AirQualityController.AirQualityService;
import AirQualityController.OpenMeteoClient;
import AlertController.AlertRepository;
import AlertController.PollutionAlertService;
import MonitoringPointController.MonitoringPoint;
import MonitoringPointController.MonitoringPointRepository;
import MonitoringPointController.MonitoringPointService;
import UserController.GroupType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class RecommendationUnitTest {
    @TempDir Path directory;
    private final LocalDateTime time = LocalDateTime.of(2026, 11, 24, 10, 0);
    private MonitoringPointRepository points;
    private ParkRepository parks;
    private TestAirQualityService air;

    @Test // row 1: all three groups, every AQI band boundary and live-reading display
    void getActivityAdvice_groupsAndAqiBoundaries_returnsCorrectAdviceAndTime() throws IOException {
        RecommendationController controller = controller();
        int[] values = {0, 50, 51, 100, 101, 150, 151, 200, 201, 300, 301, 500};
        GroupType[] groups = {GroupType.GENERAL_PUBLIC, GroupType.CHILDREN, GroupType.ELDERLY};
        String[][] expected = {
                {"Good air", "Moderate air", "Sensitive groups", "Reduce prolonged", "Avoid prolonged", "Hazardous air"},
                {"Good air", "Moderate air", "Children should reduce", "Children should avoid prolonged", "Children should avoid all", "Hazardous air"},
                {"Good air", "Moderate air", "Older adults should reduce", "Older adults should avoid prolonged", "Older adults should avoid all", "Hazardous air"}};
        for (int group = 0; group < groups.length; group++) {
            for (int i = 0; i < values.length; i++) {
                air.readings.put("DIRTY", new AirQualityReading("DIRTY", 20, 30, values[i], time, time));
                String result = controller.getActivityAdvice(groups[group], "DIRTY");
                assertTrue(result.contains(expected[group][i / 2]), groups[group] + " AQI " + values[i]);
                assertTrue(result.contains("US AQI " + values[i]));
                assertTrue(result.contains("Reading for 2026-11-24 10:00"));
                assertTrue(result.contains("Live data fetched at 2026-11-24 10:00"));
            }
        }
    }

    @Test // row 2: cached display, null group and unavailable reading
    void getActivityAdvice_cachedOrInvalidRequest_marksCacheAndRejectsInvalidInput() throws IOException {
        RecommendationController controller = controller();
        assertThrows(NullPointerException.class, () -> controller.getActivityAdvice(null, "DIRTY"));
        assertTrue(air.requests.isEmpty());
        air.readings.put("DIRTY", new AirQualityReading("DIRTY", 60, 70, 160, time, time, true));
        String result = controller.getActivityAdvice(GroupType.ELDERLY, "DIRTY");
        assertTrue(result.contains("Cached data fetched at 2026-11-24 10:00"));
        assertTrue(result.contains("Older adults should avoid prolonged"));
        assertThrows(IllegalStateException.class, () -> controller.getActivityAdvice(GroupType.CHILDREN, "UNKNOWN"));
        assertThrows(NullPointerException.class, () -> new AdviceService().getAdvice(GroupType.CHILDREN, null));
    }

    @Test // row 3: AQI first, distance second, park ID as tie-break and one read per district
    void getRecommendedParks_mixedAndTiedValues_returnsStableQualityAndDistanceOrder() throws IOException {
        RecommendationController controller = controller();
        assertEquals(List.of("NEAR", "FAR", "DIRTY"), controller.getRecommendedParks("ORIGIN").stream().map(Park::parkId).toList());
        assertEquals(1, air.requests.get("CLEAN"));
        assertEquals(1, air.requests.get("DIRTY"));
        assertEquals(1, air.requests.get("UNKNOWN"));
        ParkRecommendationService service = new ParkRecommendationService(parks, air);
        assertEquals(0, service.calculateDistance(3, 3), 0.0001);
        assertEquals(111.195, service.calculateDistance(0, 1), 0.002);
        assertThrows(IllegalArgumentException.class, () -> service.calculateDistance(91, 0));
        Files.writeString(directory.resolve("parks.json"), """
                [{"parkId":"B","name":"B","latitude":3.14,"longitude":101.69,"districtId":"Clean District"},
                 {"parkId":"A","name":"A","latitude":3.14,"longitude":101.69,"districtId":"Clean District"}]
                """);
        assertEquals(List.of("A", "B"), controller.getRecommendedParks("ORIGIN").stream().map(Park::parkId).toList());
    }

    @Test // row 4: unavailable/inactive districts, no usable data and invalid origins
    void getRecommendedParks_missingDataOrInvalidPoint_filtersOrRejectsRequest() throws IOException {
        RecommendationController controller = controller();
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.getRecommendedParks("missing"));
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.getRecommendedParks(" "));
        air.readings.remove("CLEAN");
        assertEquals(List.of("DIRTY"), controller.getRecommendedParks("ORIGIN").stream().map(Park::parkId).toList());
        points.save(new MonitoringPoint("CLEAN", "Clean", "Clean District", 3.139, 101.687, false));
        air.requests.clear();
        assertEquals(List.of("DIRTY"), controller.getRecommendedParks("ORIGIN").stream().map(Park::parkId).toList());
        assertFalse(air.requests.containsKey("CLEAN"));
        air.readings.clear();
        assertTrue(controller.getRecommendedParks("ORIGIN").isEmpty());
        points.save(new MonitoringPoint("ORIGIN", "Retired", "Origin", 3.139, 101.687, false));
        assertThrows(IllegalArgumentException.class, () -> controller.getRecommendedParks("ORIGIN"));
    }

    @Test // row 5: park lookup, legacy file values, corrupt/duplicate data and missing file
    void getRecommendedParks_parkFileChanges_loadsValidDataAndRejectsInvalidData() throws IOException {
        RecommendationController controller = controller();
        assertEquals("Near Clean", parks.findById(" NEAR ").name());
        assertNull(parks.findById("missing"));
        assertEquals(4, parks.findAll().size());
        assertEquals("DIRTY", parks.findNearByParks("ORIGIN").get(0).parkId());
        Files.writeString(directory.resolve("parks.json"), """
                [{"parkId":"A","name":"Legacy","latitude":"3.14","longitude":"101.69","districtId":"Clean District"}]
                """);
        assertEquals(3.14, parks.findById("A").latitude(), 0.0001);
        assertEquals("A", controller.getRecommendedParks("ORIGIN").get(0).parkId());
        Files.writeString(directory.resolve("parks.json"), "{bad json");
        assertThrows(IllegalStateException.class, () -> controller.getRecommendedParks("ORIGIN"));
        Files.writeString(directory.resolve("parks.json"), """
                [{"parkId":"A","name":"First","latitude":3,"longitude":101,"districtId":"Clean District"},
                 {"parkId":"A","name":"Second","latitude":3,"longitude":101,"districtId":"Clean District"}]
                """);
        assertThrows(IllegalStateException.class, () -> controller.getRecommendedParks("ORIGIN"));
        Files.delete(directory.resolve("parks.json"));
        assertTrue(controller.getRecommendedParks("ORIGIN").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new Park("P", "Park", 91, 101, "KL"));
    }

    private RecommendationController controller() throws IOException {
        points = new MonitoringPointRepository(directory.resolve("points.json"));
        points.save(new MonitoringPoint("ORIGIN", "Origin", "Origin", 3.139, 101.687, true));
        points.save(new MonitoringPoint("CLEAN", "Clean", "Clean District", 3.139, 101.687, true));
        points.save(new MonitoringPoint("DIRTY", "Dirty", "Dirty District", 3.139, 101.687, true));
        points.save(new MonitoringPoint("UNKNOWN", "Unknown", "Unknown District", 3.139, 101.687, true));
        Files.writeString(directory.resolve("parks.json"), """
                [{"parkId":"DIRTY","name":"Polluted","latitude":3.14,"longitude":101.688,"districtId":"Dirty District"},
                 {"parkId":"FAR","name":"Far Clean","latitude":3.18,"longitude":101.72,"districtId":"Clean District"},
                 {"parkId":"NEAR","name":"Near Clean","latitude":3.145,"longitude":101.69,"districtId":"Clean District"},
                 {"parkId":"UNKNOWN","name":"Unknown","latitude":3.15,"longitude":101.70,"districtId":"Unknown District"}]
                """);
        parks = new ParkRepository(directory.resolve("parks.json"), new MonitoringPointService(points));
        air = new TestAirQualityService();
        air.readings.put("CLEAN", new AirQualityReading("CLEAN", 10, 20, 40, time, time));
        air.readings.put("DIRTY", new AirQualityReading("DIRTY", 60, 70, 160, time, time));
        return new RecommendationController(new AdviceService(), new ParkRecommendationService(parks, air));
    }

    /** Handwritten local readings, like the in-memory repository in the earlier exercise. */
    private class TestAirQualityService extends AirQualityService {
        final Map<String, AirQualityReading> readings = new HashMap<>();
        final Map<String, Integer> requests = new HashMap<>();

        TestAirQualityService() {
            super(new OpenMeteoClient(), new AirQualityRepository(directory.resolve("unused-history.json")),
                    new PollutionAlertService(new AlertRepository()), new MonitoringPointService(points));
        }

        @Override public AirQualityReading getCurrentReading(String pointId) {
            requests.merge(pointId, 1, Integer::sum);
            AirQualityReading reading = readings.get(pointId);
            if (reading == null) throw new IllegalStateException("No prepared reading");
            return reading;
        }
    }
}
