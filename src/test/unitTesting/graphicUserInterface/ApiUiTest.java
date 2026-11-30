package GraphicUserInterface;

import AirQualityController.AirQualityReading;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

/** Plain JUnit tests for the added UI states; no window, network, Mockito or resources are required. */
class ApiUiTest {
    @Test
    void apiStatus_notVerifiedThenSuccessfulRefresh_showsOnlyStatusAndTime() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ApiStatusPanel panel = new ApiStatusPanel();
            assertEquals(1, labels(panel).size());
            assertEquals("Not verified", labels(panel).get(0).getText());
            assertEquals(Theme.MUTED, labels(panel).get(0).getForeground());
            panel.refreshing();
            assertEquals("Connecting to API…", labels(panel).get(0).getText());
            panel.showResult(1, 0, 0);
            assertEquals(Theme.PRIMARY_DARK, labels(panel).get(0).getForeground());
            assertTrue(labels(panel).get(0).getText().matches("Connected to API  \\|  \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
            panel.notVerified();
            assertEquals("Not verified", labels(panel).get(0).getText());
            assertEquals(Theme.MUTED, labels(panel).get(0).getForeground());
        });
    }

    @Test
    void apiStatus_historyPartialAndNoDataFailures_showsRedAndHonestSource() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ApiStatusPanel panel = new ApiStatusPanel();
            panel.showResult(0, 1, 0);
            assertEquals(Theme.API_ERROR, labels(panel).get(0).getForeground());
            assertTrue(labels(panel).get(0).getText().contains("Using historical records."));
            panel.showResult(1, 1, 1);
            assertTrue(labels(panel).get(0).getText().startsWith("Partially connected to API"));
            assertFalse(labels(panel).get(0).getText().contains("Fresh:"));
            panel.showResult(0, 0, 1);
            assertTrue(labels(panel).get(0).getText().startsWith("Not connected to API"));
            assertFalse(labels(panel).get(0).getText().contains("Using historical records"));
            panel.showResult(0, 0, 0);
            assertEquals("Not verified", labels(panel).get(0).getText());
            assertEquals(Theme.MUTED, labels(panel).get(0).getForeground());
        });
    }

    @Test
    void chart_historyCurrentAndForecast_rendersBlueCurveAndExternalThresholdLegend() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AqiChartPanel chart = new AqiChartPanel();
            LocalDateTime now = LocalDateTime.now(Theme.TIME_ZONE);
            AirQualityReading current = new AirQualityReading("MP001", 20, 30, 80, now.minusMinutes(5), now);
            chart.setReadings(List.of(new AirQualityReading("MP001", 10, 20, 40, now.minusHours(2), now), current), current,
                    List.of(new AirQualityReading("MP001", 30, 40, 160, now.plusHours(2), now)));
            String legend = labels(chart).stream().map(JLabel::getText).reduce("", (a, b) -> a + " " + b);
            assertTrue(legend.contains("System alert: AQI > 100"));
            assertTrue(legend.contains("Elderly advice: AQI ≥ 101"));
            assertTrue(legend.contains("Children advice: AQI ≥ 101"));
            assertTrue(legend.contains("General public advice: AQI ≥ 151"));
            assertTrue(paint(chart, 950, 320) > 50);
            assertTrue(paint(chart, 650, 220) > 30);
        });
    }

    @Test
    void chart_cachedAndEmptyData_labelsHistoricalSourceAndClearsPreviousReading() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AqiChartPanel chart = new AqiChartPanel();
            LocalDateTime now = LocalDateTime.now(Theme.TIME_ZONE);
            AirQualityReading saved = new AirQualityReading("MP001", 20, 30, 91, now.minusHours(2), now.minusHours(1), true);
            chart.setReadings(List.of(saved), saved,
                    List.of(new AirQualityReading("MP001", 30, 40, 120, now.plusHours(1), now.minusHours(1), true)));
            assertTrue(chart.getAccessibleContext().getAccessibleDescription().contains("historical US AQI 91"));
            assertEquals(6, labels(chart).size());
            assertTrue(paint(chart, 900, 300) > 30);
            chart.setReadings(List.of(), null, List.of());
            assertEquals("No current reading is available.", chart.getAccessibleContext().getAccessibleDescription());
        });
    }

    @Test
    void background_failedRequest_restoresControlsAndInvokesFailureCallback() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean restored = new AtomicBoolean();
        SwingUtilities.invokeAndWait(() -> {
            JPanel panel = new JPanel();
            JButton refresh = new JButton("Refresh");
            panel.add(refresh);
            Theme.background(panel, () -> { throw new IllegalStateException("Offline"); }, result -> fail("Unexpected success"),
                    error -> { restored.set(refresh.isEnabled() && error.getMessage().equals("Offline")); done.countDown(); });
            assertFalse(refresh.isEnabled());
        });
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertTrue(restored.get());
    }

    private static List<JLabel> labels(Container parent) {
        List<JLabel> result = new ArrayList<>();
        for (Component child : parent.getComponents()) {
            if (child instanceof JLabel label) result.add(label);
            if (child instanceof Container nested) result.addAll(labels(nested));
        }
        return result;
    }

    private static int paint(JPanel panel, int width, int height) {
        panel.setSize(width, height);
        layout(panel);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        panel.paint(graphics);
        graphics.dispose();
        int bluePixels = 0;
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            if ((image.getRGB(x, y) & 0xffffff) == (AqiChartPanel.BLUE.getRGB() & 0xffffff)) bluePixels++;
        }
        return bluePixels;
    }

    private static void layout(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents()) if (child instanceof Container nested) layout(nested);
    }
}
