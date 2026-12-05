package ReportController;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ReportUnitTest {
    private final ReportRepository repository = new ReportRepository();
    private final ReportController controller = new ReportController(new ReportService(repository));
    @TempDir Path directory;

    @Test // row 1: submission, identity, default state, lookup and list isolation
    void submitReport_validReport_savesDetailsAndCanBeQueried() {
        Report report = report();
        controller.submitReport(report);
        assertSame(report, controller.getReportById(report.getReportId()));
        assertEquals(List.of(report), controller.getAllReports());
        assertAll(() -> assertEquals("alice", report.getUsername()), () -> assertEquals("Smoke", report.getType()),
                () -> assertEquals("Smoke near park", report.getDescription()), () -> assertEquals("MP001", report.getPointId()),
                () -> assertEquals("Submitted", report.getStatus()), () -> assertFalse(report.isValidated()),
                () -> assertFalse(report.getReportId().isBlank()), () -> assertNotNull(report.getSubmittedAt()));
        controller.getAllReports().clear();
        assertEquals(1, controller.getAllReports().size());
        assertNull(controller.getReportById("missing"));
    }

    @Test // row 2: every required field and a null report are rejected before saving
    void submitReport_missingFields_rejectsWithoutSaving() {
        List<Report> invalid = List.of(new Report(null, "Smoke", "Description", "MP001"),
                new Report(" ", "Smoke", "Description", "MP001"), new Report("alice", null, "Description", "MP001"),
                new Report("alice", " ", "Description", "MP001"), new Report("alice", "Smoke", null, "MP001"),
                new Report("alice", "Smoke", " ", "MP001"), new Report("alice", "Smoke", "Description", null),
                new Report("alice", "Smoke", "Description", " "));
        for (Report report : invalid) {
            assertFalse(report.validate());
            assertThrows(IllegalArgumentException.class, () -> controller.submitReport(report));
        }
        assertThrows(NullPointerException.class, () -> controller.submitReport(null));
        assertTrue(controller.getAllReports().isEmpty());
    }

    @Test // row 3: all statuses, verification flag and invalid/missing status updates
    void updateStatus_validAndInvalidChanges_preservesReportAndValidation() {
        Report report = report();
        report.setValidated(true);
        controller.submitReport(report);
        for (String status : List.of("Under review", "Action taken", "Resolved", "Dismissed", "Submitted")) {
            controller.updateStatus(report.getReportId(), status);
            assertEquals(status, controller.getReportById(report.getReportId()).getStatus());
            assertEquals(1, controller.getAllReports().size());
            assertTrue(report.isValidated());
        }
        assertThrows(IllegalArgumentException.class, () -> controller.updateStatus(report.getReportId(), "Unknown"));
        assertThrows(IllegalArgumentException.class, () -> controller.updateStatus(report.getReportId(), null));
        assertThrows(IllegalArgumentException.class, () -> controller.updateStatus("missing", "Resolved"));
        assertEquals("Submitted", report.getStatus());
        report.setValidated(false);
        assertFalse(report.isValidated());
    }

    @Test // row 4: file persistence preserves escaped text, identity, timestamps and updated status
    void submitReport_fileRepository_restoresDetailsAfterReload() {
        Path file = directory.resolve("reports.json");
        ReportController persistent = new ReportController(new ReportService(new ReportRepository(file)));
        assertTrue(persistent.getAllReports().isEmpty());
        Report report = new Report("alice", "Smoke", "Smoke at \"入口\"\nnear \\ park", "MP001");
        report.setValidated(true);
        persistent.submitReport(report);
        persistent.updateStatus(report.getReportId(), "Resolved");
        ReportController reopened = new ReportController(new ReportService(new ReportRepository(file)));
        Report restored = reopened.getReportById(report.getReportId());
        assertEquals(report.getDescription(), restored.getDescription());
        assertEquals(report.getSubmittedAt(), restored.getSubmittedAt());
        assertEquals(report.getReportId(), restored.getReportId());
        assertEquals("Resolved", restored.getStatus());
        assertTrue(restored.isValidated());
        assertEquals(1, reopened.getAllReports().size());
    }

    @Test // row 5: a failed save must roll the report status back
    void updateStatus_repositoryFailure_restoresPreviousStatus() {
        Report report = report();
        ReportRepository failing = new ReportRepository() {
            @Override public Report findById(String id) { return report; }
            @Override public void save(Report value) { throw new IllegalStateException("Save failed"); }
        };
        ReportController failingController = new ReportController(new ReportService(failing));
        assertThrows(IllegalStateException.class, () -> failingController.updateStatus(report.getReportId(), "Resolved"));
        assertEquals("Submitted", report.getStatus());
        assertFalse(report.isValidated());
    }

    private Report report() { return new Report("alice", "Smoke", "Smoke near park", "MP001"); }
}
