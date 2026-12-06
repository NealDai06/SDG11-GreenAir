package GraphicUserInterface;

import javax.swing.*;
import java.awt.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Presentation of the most recent explicit air-quality refresh, not a background connectivity probe. */
final class ApiStatusPanel extends JPanel {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final JLabel status = Theme.heading("Not verified");

    ApiStatusPanel() {
        super(new BorderLayout());
        setBackground(Theme.CARD);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(7, 18, 8, 18)));
        setPreferredSize(new Dimension(100, 38));
        status.setForeground(Theme.MUTED);
        add(status, BorderLayout.CENTER);
        getAccessibleContext().setAccessibleName("API refresh status");
    }

    void notVerified() {
        status.setText("Not verified");
        status.setForeground(Theme.MUTED);
    }

    void refreshing() {
        status.setText("Connecting to API…");
        status.setForeground(Theme.MUTED);
    }

    void showResult(int fresh, int history, int unavailable) {
        if (fresh + history + unavailable == 0) {
            notVerified();
            return;
        }
        boolean failed = history > 0 || unavailable > 0;
        status.setForeground(failed ? Theme.API_ERROR : Theme.PRIMARY_DARK);
        String connection = !failed ? "Connected to API" : fresh > 0 ? "Partially connected to API" : "Not connected to API";
        status.setText(connection + "  |  " + LocalDateTime.now(Theme.TIME_ZONE).format(TIME)
                + (history > 0 ? "  —  Using historical records." : ""));
    }
}
