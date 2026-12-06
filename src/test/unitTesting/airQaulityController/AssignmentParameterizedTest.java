package AirQualityController;

import AlertController.*;
import RecommendationController.AdviceService;
import UserController.GroupType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;

/** Additional assignment cases; all inputs are local and deterministic. */
class AssignmentParameterizedTest {
    @ParameterizedTest(name = "AQI {0}: {1} alerts")
    @CsvSource({"100, 0", "101, 1"})
    void checkThreshold_boundaryAqi_createsExpectedAlertCount(int aqi, int count) {
        AlertRepository repository = new AlertRepository();
        new PollutionAlertService(repository).checkThreshold("KL", aqi);
        assertEquals(count, repository.findAll().size());
    }

    @ParameterizedTest(name = "{0} at AQI {1}")
    @CsvSource({"GENERAL_PUBLIC, 100, Moderate air", "CHILDREN, 101, Children should reduce",
            "ELDERLY, 101, Older adults should reduce"})
    void getAdvice_groupAndAqi_returnsGroupSpecificMessage(GroupType group, int aqi, String expected) {
        LocalDateTime time = LocalDateTime.of(2026, 12, 5, 10, 0);
        AirQualityReading reading = new AirQualityReading("MP001", 20, 30, aqi, time, time);
        assertTrue(new AdviceService().getAdvice(group, reading).contains(expected));
    }

    @ParameterizedTest(name = "invalid coordinates {0}, {1}")
    @CsvSource({"91, 0", "0, 181", "NaN, 0"})
    void fetchAirQuality_invalidCoordinates_throwsBeforeRequest(double latitude, double longitude) {
        OpenMeteoClient client = new OpenMeteoClient();
        assertThrows(IllegalArgumentException.class, () -> client.fetchAirQuality(latitude, longitude));
    }
}
