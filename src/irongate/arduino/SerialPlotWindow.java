package irongate.arduino;

import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.*;

/** The text-based IronC panel opens this window on demand. */
final class SerialPlotWindow {
    private final Plotter.Model model;
    private JFrame window;

    SerialPlotWindow(Plotter.Model model) {
        this.model = model;
    }

    void show() {
        if (GraphicsEnvironment.isHeadless()) throw new IllegalStateException("Serial Plotter needs a desktop session.");
        SwingUtilities.invokeLater(this::open);
    }

    private void open() {
        if (window != null && window.isDisplayable()) {
            window.toFront();
            return;
        }
        JFrame frame = new JFrame("Arduino Serial Plotter");
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        Chart chart = new Chart();
        JLabel legend = new JLabel("Signals");
        JPanel signals = new JPanel();
        signals.setLayout(new BoxLayout(signals, BoxLayout.Y_AXIS));
        JScrollPane signalScroll = new JScrollPane(signals);
        signalScroll.setPreferredSize(new Dimension(210, 120));
        JPanel sidebar = new JPanel(new BorderLayout(0, 6));
        sidebar.setBorder(BorderFactory.createEmptyBorder(12, 0, 12, 12));
        sidebar.add(legend, BorderLayout.NORTH);
        sidebar.add(signalScroll, BorderLayout.CENTER);

        JToggleButton pause = new JToggleButton("Pause");
        JButton clear = new JButton("Clear");
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEADING));
        toolbar.add(pause);
        toolbar.add(clear);
        java.util.Set<String> hidden = new java.util.HashSet<>();
        java.util.Set<String> listed = new java.util.LinkedHashSet<>();
        Runnable refresh = () -> {
            var data = model.samples();
            if (!listed.equals(data.keySet())) {
                listed.clear();
                listed.addAll(data.keySet());
                hidden.retainAll(listed);
                signals.removeAll();
                for (String name : listed) {
                    JCheckBox visible = new JCheckBox(name, !hidden.contains(name));
                    visible.putClientProperty("html.disable", true);
                    visible.setForeground(color(name));
                    visible.addActionListener(event -> {
                        if (visible.isSelected()) hidden.remove(name);
                        else hidden.add(name);
                        chart.hidden = java.util.Set.copyOf(hidden);
                        chart.repaint();
                    });
                    signals.add(visible);
                }
                signals.revalidate();
                signals.repaint();
            }
            chart.data = data;
            chart.hidden = java.util.Set.copyOf(hidden);
            chart.repaint();
        };
        Timer timer = new Timer(125, event -> {
            if (!pause.isSelected()) refresh.run();
        });
        pause.addActionListener(event -> {
            pause.setText(pause.isSelected() ? "Resume" : "Pause");
            if (!pause.isSelected()) refresh.run();
        });
        clear.addActionListener(event -> {
            model.clear();
            refresh.run();
        });
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent event) {
                timer.stop();
                if (window == frame) window = null;
            }
        });
        frame.add(toolbar, BorderLayout.NORTH);
        frame.add(chart, BorderLayout.CENTER);
        frame.add(sidebar, BorderLayout.EAST);
        frame.setMinimumSize(new Dimension(590, 320));
        frame.setSize(900, 500);
        frame.setLocationByPlatform(true);
        window = frame;
        refresh.run();
        frame.setVisible(true);
        timer.start();
    }

    void close() {
        SwingUtilities.invokeLater(() -> {
            if (window != null) window.dispose();
        });
    }

    private static Color color(String name) {
        return Color.getHSBColor(Math.floorMod(name.hashCode(), 360) / 360f, .72f, .78f);
    }

    private static final class Chart extends JPanel {
        private static final long serialVersionUID = 1L;
        Map<String, List<Plotter.Sample>> data = Map.of();
        java.util.Set<String> hidden = java.util.Set.of();

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                draw(g);
            } finally {
                g.dispose();
            }
        }

        private void draw(Graphics2D g) {
            int left = 72;
            int top = 22;
            int width = getWidth() - left - 22;
            int height = getHeight() - top - 42;
            if (width <= 0 || height <= 0) return;
            var series = data.entrySet().stream().filter(entry -> !hidden.contains(entry.getKey())).toList();
            var bounds = series.stream().flatMap(entry -> entry.getValue().stream()).mapToDouble(Plotter.Sample::value)
                    .summaryStatistics();
            g.setColor(getForeground());
            if (bounds.getCount() == 0) {
                g.drawString("Open a serial monitor and send numeric data to begin.", 18, 28);
                return;
            }
            long newest = series.stream().flatMap(entry -> entry.getValue().stream()).map(Plotter.Sample::time)
                    .mapToLong(Instant::toEpochMilli).max().orElse(0);
            long oldest = series.stream().flatMap(entry -> entry.getValue().stream()).map(Plotter.Sample::time)
                    .mapToLong(Instant::toEpochMilli).min().orElse(newest);
            double timeRange = Math.max(1000, (double) newest - oldest);
            double scale = Math.max(1, Math.max(Math.abs(bounds.getMin()), Math.abs(bounds.getMax())));
            double low = bounds.getMin() / scale;
            double high = bounds.getMax() / scale;
            if (low == high) {
                low -= .05;
                high += .05;
            }
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            for (int i = 0; i <= 4; i++) {
                double portion = i / 4.0;
                int y = top + (int) (height * portion);
                g.setColor(new Color(getForeground().getRed(), getForeground().getGreen(), getForeground().getBlue(), 45));
                g.drawLine(left, y, left + width, y);
                g.setColor(getForeground());
                g.drawString(String.format(Locale.ROOT, "%.4g", (high * (1 - portion) + low * portion) * scale), 7, y + 4);
            }
            g.drawString(String.format(Locale.ROOT, "%.1f s ago", timeRange / 1000), left, top + height + 24);
            g.drawString("Latest", left + width - 38, top + height + 24);
            g.clipRect(left, top, width + 1, height + 1);
            g.setStroke(new BasicStroke(1.6f));
            for (var entry : series) {
                g.setColor(color(entry.getKey()));
                int previousX = 0;
                int previousY = 0;
                boolean first = true;
                for (Plotter.Sample point : entry.getValue()) {
                    double age = (double) newest - point.time().toEpochMilli();
                    int x = left + (int) Math.round(width * (1 - age / timeRange));
                    int y = top + (int) Math.round(height * (high - point.value() / scale) / (high - low));
                    if (first) g.fillOval(x - 2, y - 2, 4, 4);
                    else g.drawLine(previousX, previousY, x, y);
                    previousX = x;
                    previousY = y;
                    first = false;
                }
            }
        }
    }
}
