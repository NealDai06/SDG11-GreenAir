package MonitoringPointController;

import UserController.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class MonitoringPointUnitTest {
    @TempDir Path directory;
    private final UserRole admin = UserRole.ADMINISTRATOR;

    @Test // row 1: create, both save overloads, lookup, update and duplicate rejection
    void save_createAndEditPoint_preservesIdentityAndRejectsDuplicateName() {
        MonitoringPointController controller = controller();
        MonitoringPoint point = controller.save(admin, "", " Station ", " KL ", 3.139, 101.687, true);
        assertEquals("MP001", point.id());
        assertEquals("Station", point.name());
        assertEquals("KL", point.district());
        assertEquals(point, controller.getPointById(point.id()));
        MonitoringPoint updated = controller.save(admin, new MonitoringPoint(point.id(), "Station", "India", 28.61, 77.21, true));
        assertEquals(point.id(), updated.id());
        assertEquals(List.of(updated), controller.listPoints(admin));
        assertEquals(updated, repository().findById(point.id()).orElseThrow());
        assertEquals(directory.resolve("points.json"), controller.pointFile());
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class,
                () -> controller.save(admin, "", " station ", "PJ", 3, 101, true));
        assertEquals(1, controller.getAllPoints().size());
    }

    @Test // row 2: public list, sorted unique active districts and district centre
    void activeDistricts_mixedPoints_returnsSelectionAndAverageCentre() {
        MonitoringPointController controller = controller();
        controller.save(admin, "", "A", "KL", 2, 100, true);
        controller.save(admin, "", "B", "kl", 4, 104, true);
        controller.save(admin, "", "C", "PJ", 3, 101, true);
        controller.save(admin, "", "D", "Hidden", 3, 101, false);
        assertEquals(4, controller.getAllPoints().size());
        assertEquals(List.of("KL", "PJ"), controller.activeDistricts());
        assertArrayEquals(new double[]{3, 102}, controller.districtCentre(" kl ").orElseThrow(), 0.0001);
        assertTrue(controller.districtCentre(null).isEmpty());
        assertTrue(controller.districtCentre("missing").isEmpty());
        MonitoringPointService service = new MonitoringPointService(repository());
        service.districtsForSelection().clear();
        assertEquals(List.of("KL", "PJ"), service.activeDistricts());
    }

    @Test // row 3: deactivate, reactivate, delete and reject unknown IDs
    void setActive_andDelete_updatesPointAndDistrictAvailability() {
        MonitoringPointController controller = controller();
        MonitoringPoint point = controller.save(admin, "", "Station", "KL", 3, 101, true);
        assertFalse(controller.setActive(admin, point.id(), false).active());
        assertTrue(controller.activeDistricts().isEmpty());
        assertEquals(1, controller.getAllPoints().size());
        assertTrue(controller.setActive(admin, point.id(), true).active());
        assertEquals(List.of("KL"), controller.activeDistricts());
        controller.delete(admin, point.id());
        assertTrue(controller.getAllPoints().isEmpty());
        assertTrue(controller.activeDistricts().isEmpty());
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.getPointById(point.id()));
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.setActive(admin, "missing", false));
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.delete(admin, "missing"));
    }

    @Test // row 4: every administrator operation rejects unauthorised roles
    void administration_missingOrNonAdminRole_rejectsProtectedActions() {
        MonitoringPointController controller = controller();
        for (UserRole role : Arrays.asList(null, UserRole.RESIDENT, UserRole.ENVIRONMENT_OFFICER)) {
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.listPoints(role));
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class,
                    () -> controller.save(role, "", "Station", "KL", 3, 101, true));
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class,
                    () -> controller.save(role, new MonitoringPoint("", "Station", "KL", 3, 101, true)));
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.setActive(role, "MP001", false));
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.delete(role, "MP001"));
        }
        assertTrue(controller.getAllPoints().isEmpty());
    }

    @Test // row 5: required text, coordinate boundaries, invalid numbers and null record
    void save_invalidInputAndBoundaryValues_validatesBeforeSaving() {
        MonitoringPointController controller = controller();
        for (String text : Arrays.asList(null, " ", "x".repeat(61))) {
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class,
                    () -> controller.save(admin, "", text, "KL", 3, 101, true));
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class,
                    () -> controller.save(admin, "", "Station", text, 3, 101, true));
        }
        for (double value : new double[]{-181, 181, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class,
                    () -> controller.save(admin, "", "Station", "KL", value, 101, true));
            assertThrows(MonitoringPointService.MonitoringPointRequestException.class,
                    () -> controller.save(admin, "", "Station", "KL", 3, value, true));
        }
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.save(admin, (MonitoringPoint) null));
        assertThrows(MonitoringPointService.MonitoringPointRequestException.class, () -> controller.getPointById(" "));
        assertEquals(-90, controller.save(admin, "", "South", "A", -90, -180, true).latitude());
        assertEquals(180, controller.save(admin, "", "North", "B", 90, 180, true).longitude());
    }

    private MonitoringPointRepository repository() { return new MonitoringPointRepository(directory.resolve("points.json")); }
    private MonitoringPointController controller() { return new MonitoringPointController(repository()); }
}
