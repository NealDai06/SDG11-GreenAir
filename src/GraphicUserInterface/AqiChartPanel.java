package GraphicUserInterface;

import AirQualityController.AirQualityReading;
import RecommendationController.RecommendationStrategy;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.TreeMap;

/** A Swing view of controller-provided readings; it neither fetches data nor evaluates alerts. */
final class AqiChartPanel extends JPanel {
    static final int SYSTEM_THRESHOLD = RecommendationStrategy.MODERATE_MAX_AQI;
    static final int SENSITIVE_START = RecommendationStrategy.MODERATE_MAX_AQI + 1;
    static final int PUBLIC_START = RecommendationStrategy.SENSITIVE_MAX_AQI + 1;
    static final Color BLUE = new Color(0x1565C0);
    static final Color ELDERLY = new Color(0x7B1FA2);
    static final Color CHILDREN = new Color(0xA15C00);
    static final Color PUBLIC = new Color(0x007D78);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private final Plot plot = new Plot();
    private List<AirQualityReading> readings = List.of();
    private AirQualityReading current;
    private LocalDateTime now;

    AqiChartPanel() {
        super(new BorderLayout(0, 8));
        setBackground(Theme.CARD);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.LINE),
                BorderFactory.createEmptyBorder(8, 12, 8, 12)));
        add(plot, BorderLayout.CENTER);
        add(legend(), BorderLayout.SOUTH);
        getAccessibleContext().setAccessibleName("US AQI history and forecast chart");
    }

    void setReadings(List<AirQualityReading> history, AirQualityReading latest, List<AirQualityReading> forecast) {
        now = LocalDateTime.now(Theme.TIME_ZONE);
        current = latest;
        TreeMap<LocalDateTime, AirQualityReading> ordered = new TreeMap<>();
        forecast.stream().filter(reading -> reading.validTime().isAfter(now))
                .forEach(reading -> ordered.put(reading.validTime(), reading));
        history.stream().filter(reading -> !reading.validTime().isAfter(now))
                .forEach(reading -> ordered.put(reading.validTime(), reading));
        if (latest != null) ordered.put(latest.validTime(), latest);
        readings = List.copyOf(ordered.values());
        getAccessibleContext().setAccessibleDescription(latest == null ? "No current reading is available."
                : "Latest " + (latest.cached() ? "historical " : "") + "US AQI " + latest.usAqi() + " at " + latest.validTime());
        plot.repaint();
    }

    private JPanel legend() {
        JPanel keys = new JPanel(new GridLayout(0, 2, 14, 4));
        keys.setOpaque(false);
        keys.add(key("—  History/current (solid blue)", BLUE));
        keys.add(key("┄  Forecast (dashed blue)", BLUE));
        keys.add(key("┄  System alert: AQI > " + SYSTEM_THRESHOLD, Theme.API_ERROR));
        keys.add(key("┄  General public advice: AQI ≥ " + PUBLIC_START, PUBLIC));
        keys.add(key("┄  Elderly advice: AQI ≥ " + SENSITIVE_START, ELDERLY));
        keys.add(key("┄  Children advice: AQI ≥ " + SENSITIVE_START, CHILDREN));
        return keys;
    }

    private JLabel key(String text, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(Theme.BODY.deriveFont(12f));
        label.setForeground(color);
        return label;
    }

    private final class Plot extends JPanel {
        private LocalDateTime start;
        private LocalDateTime end;
        private double maximum;
        private int left, top, width, height;

        Plot() {
            setBackground(Theme.CARD);
            setPreferredSize(new Dimension(700, 260));
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setFont(Theme.BODY.deriveFont(11f));
                if (readings.isEmpty()) {
                    g.setColor(Theme.MUTED);
                    centered(g, "No readings available for this location.", getWidth() / 2, getHeight() / 2);
                    return;
                }
                layoutPlot();
                axes(g);
                thresholds(g);
                curve(g);
                currentValue(g);
            } finally { g.dispose(); }
        }

        private void layoutPlot() {
            left = 48;
            top = 25;
            width = Math.max(1, getWidth() - left - 20);
            height = Math.max(1, getHeight() - top - 46);
            start = readings.get(0).validTime();
            end = readings.get(readings.size() - 1).validTime();
            if (now.isBefore(start)) start = now;
            if (now.isAfter(end)) end = now;
            if (!end.isAfter(start)) { start = start.minusHours(1); end = end.plusHours(1); }
            maximum = Math.ceil(Math.max(180, readings.stream().mapToInt(AirQualityReading::usAqi)
                    .max().orElse(0) * 1.18) / 50.0) * 50;
        }

        private double x(LocalDateTime time) {
            return left + Duration.between(start, time).toMillis() * (double) width / Duration.between(start, end).toMillis();
        }

        private double y(double value) { return top + height - value * height / maximum; }

        private void axes(Graphics2D g) {
            for (int i = 0; i <= 5; i++) {
                int value = (int) (maximum * i / 5);
                int py = (int) y(value);
                g.setColor(Theme.LINE);
                g.drawLine(left, py, left + width, py);
                g.setColor(Theme.MUTED);
                g.drawString(String.valueOf(value), left - 8 - g.getFontMetrics().stringWidth(String.valueOf(value)), py + 4);
                LocalDateTime time = start.plusSeconds(Duration.between(start, end).getSeconds() * i / 5);
                int px = (int) x(time);
                centered(g, time.format(DATE), px, top + height + 17);
                centered(g, time.format(HOUR), px, top + height + 32);
            }
            g.setColor(Theme.TEXT);
            g.drawString("US AQI", 2, 14);
            g.setColor(Theme.MUTED);
            g.setStroke(dashed(1, new float[]{3, 5}, 0));
            g.draw(new Line2D.Double(x(now), top, x(now), top + height));
            centered(g, "Now", (int) Math.max(left + 13, Math.min(left + width - 13, x(now))), 15);
        }

        private void thresholds(Graphics2D g) {
            horizontal(g, SYSTEM_THRESHOLD, Theme.API_ERROR, new float[]{8, 5}, 0);
            horizontal(g, PUBLIC_START, PUBLIC, new float[]{4, 5}, 0);
            horizontal(g, SENSITIVE_START, ELDERLY, new float[]{7, 7}, 0);
            horizontal(g, SENSITIVE_START, CHILDREN, new float[]{7, 7}, 7);
        }

        private void horizontal(Graphics2D g, int value, Color color, float[] pattern, float phase) {
            g.setColor(color);
            g.setStroke(dashed(1.3f, pattern, phase));
            g.draw(new Line2D.Double(left, y(value), left + width, y(value)));
        }

        private void curve(Graphics2D g) {
            g.setColor(BLUE);
            for (int i = 1; i < readings.size(); i++) {
                AirQualityReading a = readings.get(i - 1), b = readings.get(i);
                double ax = x(a.validTime()), ay = y(a.usAqi()), bx = x(b.validTime()), by = y(b.usAqi());
                if (!a.validTime().isAfter(now) && b.validTime().isAfter(now)) {
                    double nx = x(now), ny = ay + (by - ay) * (nx - ax) / (bx - ax);
                    segment(g, ax, ay, nx, ny, false);
                    segment(g, nx, ny, bx, by, true);
                } else segment(g, ax, ay, bx, by, b.validTime().isAfter(now));
            }
            if (readings.size() == 1) {
                AirQualityReading only = readings.get(0);
                g.fillOval((int) x(only.validTime()) - 3, (int) y(only.usAqi()) - 3, 6, 6);
            }
        }

        private void segment(Graphics2D g, double ax, double ay, double bx, double by, boolean forecast) {
            g.setStroke(forecast ? dashed(2.3f, new float[]{7, 5}, 0) : new BasicStroke(2.3f));
            g.draw(new Line2D.Double(ax, ay, bx, by));
        }

        private void currentValue(Graphics2D g) {
            if (current == null) return;
            int px = (int) x(current.validTime()), py = (int) y(current.usAqi());
            String label = (current.cached() ? "Latest history: " : "Current: ") + current.usAqi();
            if (current.cached()) label += " (" + current.validTime().format(DATE) + " " + current.validTime().format(HOUR) + ")";
            g.setFont(Theme.BODY.deriveFont(Font.BOLD, 12f));
            int labelWidth = g.getFontMetrics().stringWidth(label) + 14;
            int lx = Math.max(left, Math.min(px + 10, left + width - labelWidth));
            int ly = Math.max(top + 5, Math.min(py - 25, top + height - 25));
            g.setColor(Theme.CARD);
            g.fillRoundRect(lx, ly, labelWidth, 23, 6, 6);
            g.setColor(BLUE);
            g.fillOval(px - 4, py - 4, 8, 8);
            g.drawString(label, lx + 7, ly + 16);
        }

        private void centered(Graphics2D g, String text, int center, int baseline) {
            g.drawString(text, center - g.getFontMetrics().stringWidth(text) / 2, baseline);
        }
    }

    private static BasicStroke dashed(float width, float[] pattern, float phase) {
        return new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10, pattern, phase);
    }
}
