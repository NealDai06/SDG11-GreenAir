package GraphicUserInterface;

import AirQualityController.*;
import AlertController.*;
import MonitoringPointController.*;
import RecommendationController.*;
import ReportController.*;
import UserController.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import static org.junit.jupiter.api.Assertions.*;

/** Component integration checks. Frames remain hidden; all Swing access uses the EDT. */
class DashboardUnitTest {
    @TempDir Path directory;
    private MainFrame frame;
    private MainFrame.Controllers controllers;

    @Test
    void createFrame_restartedWithSameDirectory_restoresPublishedAlert() throws Exception {
        String previous = System.getProperty("greenair.data");
        System.setProperty("greenair.data", directory.toString());
        try {
            PollutionAlert original = edt(() -> {
                frame = GreenAirApp.createFrame();
                MainFrame.Controllers connected = field(frame, "controllers");
                connected.alert().checkAirQuality("Kuala Lumpur", 101);
                return connected.alert().getOfficerAlerts().get(0);
            });
            assertTrue(Files.exists(directory.resolve("alerts.json")));
            edt(() -> {
                frame.dispose();
                frame = GreenAirApp.createFrame();
                MainFrame.Controllers connected = field(frame, "controllers");
                List<PollutionAlert> history = connected.alert().getOfficerAlerts();
                assertEquals(1, history.size());
                assertEquals(original.getAlertId(), history.get(0).getAlertId());
                assertEquals(original.getTimestamp(), history.get(0).getTimestamp());
                assertFalse(frame.isVisible());
                return null;
            });
        } finally {
            edt(() -> { if (frame != null) frame.dispose(); return null; });
            if (previous == null) System.clearProperty("greenair.data"); else System.setProperty("greenair.data", previous);
        }
    }

    @Test
    void createFrame_emptyDirectory_seedsDataAndBuildsNavigation() throws Exception {
        String previous = System.getProperty("greenair.data");
        System.setProperty("greenair.data", directory.toString());
        try {
            edt(() -> { frame = GreenAirApp.createFrame(); return null; });
            assertTrue(Files.exists(directory.resolve("users.json")));
            assertEquals(10, new MonitoringPointRepository(directory.resolve("monitoring_points.json")).findAll().size());
            assertEquals(3, new ProfileRepository(directory.resolve("users.json")).findAll().size());
            edt(() -> {
                assertFalse(frame.isVisible());
                assertEquals("GreenAir Klang Valley", frame.getTitle());
                frame.showRegister(); frame.show(MainFrame.LOGIN); frame.logout();
                assertNull(frame.currentUser()); return null;
            });
        } finally {
            edt(() -> { if (frame != null) frame.dispose(); return null; });
            if (previous == null) System.clearProperty("greenair.data"); else System.setProperty("greenair.data", previous);
        }
    }

    @Test
    void openDashboard_eachRole_loadsCorrectTablesAndClearsSession() throws Exception {
        setup();
        try {
            edt(() -> { frame.openDashboard(controllers.user().logIn("resident")); return null; });
            ResidentView resident = field(frame, "residentView");
            waitFor(() -> model(resident,"regionModel").getRowCount()==3);
            edt(() -> {
                assertEquals(6, components(resident,JTabbedPane.class).get(0).getTabCount());
                frame.refreshSession(frame.currentUser());
                frame.logout(); frame.openDashboard(controllers.user().logIn("officer")); return null;
            });
            OfficerView officer = field(frame,"officerView");
            waitFor(() -> model(officer,"overviewModel").getRowCount()==3);
            edt(() -> {
                assertEquals(1,model(officer,"reportModel").getRowCount());
                assertEquals(1,model(officer,"alertModel").getRowCount());
                JTable reports = field(officer,"reportTable"); reports.setRowSelectionInterval(0,0);
                JTextArea details=field(officer,"reportDetail"); assertEquals("Smoke near park",details.getText());
                JComboBox<String> status=field(officer,"statusCombo");status.setSelectedItem("Under review");
                button(officer,"Update status").doClick();
                assertEquals("Under review",controllers.report().getAllReports().get(0).getStatus());
                frame.logout(); frame.openDashboard(controllers.user().logIn("admin"));
                AdminView admin=field(frame,"adminView");
                assertEquals(3,model(admin,"userModel").getRowCount());
                assertEquals(3,model(admin,"pointModel").getRowCount());
                JTable points=field(admin,"pointTable");points.setRowSelectionInterval(0,0);
                JTextField id=field(admin,"idField");assertEquals("MP001",id.getText());
                button(admin,"New").doClick();assertEquals("",id.getText());
                frame.logout();assertFalse(controllers.user().isLoggedIn());return null;
            });
        } finally { edt(() -> { frame.dispose();return null; }); }
    }

    @Test
    void residentRefresh_localReadings_displaysMetricsAdviceAndParks() throws Exception {
        setup();
        try {
            edt(() -> { frame.openDashboard(controllers.user().logIn("resident"));return null; });
            ResidentView resident=field(frame,"residentView");
            waitFor(() -> model(resident,"regionModel").getRowCount()==3);
            edt(() -> {
                JComboBox<String> district=field(resident,"aqDistrict");district.setSelectedItem("KL");
                button(resident,"Refresh air quality").doClick();return null;
            });
            waitFor(() -> ((JLabel)field(resident,"aqiValue")).getText().equals("80"));
            edt(() -> {
                assertEquals("20.0",((JLabel)field(resident,"pm25Value")).getText());
                assertEquals("30.0",((JLabel)field(resident,"pm10Value")).getText());
                button(resident,"Get advice").doClick();return null;
            });
            waitFor(() -> ((JTextArea)field(resident,"adviceArea")).getText().contains("US AQI"));
            edt(() -> { button(resident,"Find parks").doClick();return null; });
            waitFor(() -> model(resident,"parkModel").getRowCount()==1);
            edt(() -> { assertEquals("Test Park",model(resident,"parkModel").getValueAt(0,0));return null; });
        } finally { edt(() -> { frame.dispose();return null; }); }
    }

    private void setup() throws Exception {
        ProfileRepository users=new ProfileRepository(directory.resolve("users.json"));
        users.save(new UserProfile("U001","admin","Admin",UserRole.ADMINISTRATOR,GroupType.GENERAL_PUBLIC,true,List.of()));
        users.save(new UserProfile("U002","officer","Officer",UserRole.ENVIRONMENT_OFFICER,GroupType.GENERAL_PUBLIC,true,List.of()));
        users.save(new UserProfile("U003","resident","Resident",UserRole.RESIDENT,GroupType.CHILDREN,true,List.of("KL")));
        MonitoringPointRepository points=new MonitoringPointRepository(directory.resolve("monitoring_points.json"));
        points.save(new MonitoringPoint("MP001","KL Station","KL",3,101,true));
        points.save(new MonitoringPoint("MP002","PJ Station","PJ",3.1,101.1,true));
        points.save(new MonitoringPoint("MP003","Missing Station","Unavailable",3.2,101.2,true));
        MonitoringPointService monitoring=new MonitoringPointService(points);
        PollutionAlertService alerts=new PollutionAlertService(new AlertRepository());
        alerts.checkThreshold("Other",160);
        AirQualityService air=new AirQualityService(new OpenMeteoClient(),new AirQualityRepository(directory.resolve("air_history.json")),alerts,monitoring) {
            @Override public AirQualityReading getCurrentReading(String id) {
                if(id.equals("MP003"))throw new IllegalStateException("No data");
                LocalDateTime now=LocalDateTime.of(2026,12,5,10,0);
                return new AirQualityReading(id,20,30,80,now,now,id.equals("MP002"));
            }
            @Override public AirQualityReading refresh(String id){return getCurrentReading(id);}
            @Override public List<AirQualityReading> getHistory(String id){return List.of(getCurrentReading(id));}
            @Override public List<AirQualityReading> getForecast(String id){return List.of();}
        };
        Path parkFile=directory.resolve("parks.json");
        Files.writeString(parkFile,"[{\"parkId\":\"P001\",\"name\":\"Test Park\",\"latitude\":3.0,\"longitude\":101.0,\"districtId\":\"KL\"}]");
        ReportController reports=new ReportController(new ReportService(new ReportRepository()));
        reports.submitReport(new Report("resident","Smoke","Smoke near park","MP001"));
        controllers=new MainFrame.Controllers(new UserController(users),new MonitoringPointController(monitoring),new AirQualityController(air),
                new RecommendationController(new AdviceService(),new ParkRecommendationService(new ParkRepository(parkFile,monitoring),air)),
                new AlertController(alerts),reports);
        edt(() -> { frame=new MainFrame(controllers);return null; });
    }
    private static <T> T edt(Callable<T> work) throws Exception {
        java.util.concurrent.FutureTask<T> task=new java.util.concurrent.FutureTask<>(work);
        SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static void waitFor(Callable<Boolean> condition) throws Exception {
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while(System.nanoTime()<end){if(edt(condition))return;Thread.sleep(20);}
        fail("Timed out waiting for Swing worker output");
    }
    @SuppressWarnings("unchecked") private static <T> T field(Object object,String name) throws Exception {
        Field f=object.getClass().getDeclaredField(name);f.setAccessible(true);return (T)f.get(object);
    }
    private static DefaultTableModel model(Object o,String name) throws Exception{return field(o,name);}
    private static JButton button(Container c,String text){return components(c,JButton.class).stream().filter(b->b.getText().equals(text)).findFirst().orElseThrow();}
    private static <T> List<T> components(Container c,Class<T> type){
        List<T> found=new java.util.ArrayList<>();
        for(Component item:c.getComponents()){if(type.isInstance(item))found.add(type.cast(item));if(item instanceof Container child)found.addAll(components(child,type));}
        return found;
    }
}
