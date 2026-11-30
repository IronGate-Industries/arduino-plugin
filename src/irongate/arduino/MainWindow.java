package irongate.arduino;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;

/** The plugin window. Long work runs on background threads; Swing is only touched on the event thread. */
public final class MainWindow extends JFrame {
    private static final Color[] PALETTE = {
            new Color(0x1f77b4), new Color(0xd62728), new Color(0x2ca02c), new Color(0xff7f0e),
            new Color(0x9467bd), new Color(0x8c564b), new Color(0xe377c2), new Color(0x17becf)};
    private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 13);
    private static final String TITLE = "IronC Arduino";

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** One board in the flash plan, with its live state. */
    private static final class PlanRow {
        Flash.Assignment a;
        String state = "ready";
        String detail = "";

        PlanRow(Flash.Assignment a) { this.a = a; }
    }

    private final App app;
    private final JTabbedPane tabs = new JTabbedPane();
    private final JLabel status = new JLabel(" ");
    private final List<Boards.Port> ports = new ArrayList<>();
    private final List<PlanRow> plan = new ArrayList<>();
    private final List<HilTests.Verdict> verdicts = new ArrayList<>();
    private final List<History.Entry> historyRows = new ArrayList<>();
    private final List<BuildReport.Diagnostic> diags = new ArrayList<>();
    private final Set<String> knownLabels = new LinkedHashSet<>();
    private Path diagBase;
    private String renderKey = "";
    private long renderVersion = -1;

    // Boards & Flash
    private final DefaultTableModel portModel = readOnly("Name", "Board", "Port", "Serial", "Board type");
    private final JTable portTable = new JTable(portModel);
    private final DefaultTableModel planModel = readOnly("Name", "Port", "Board type", "Firmware", "State", "Detail");
    private final JTable planTable = new JTable(planModel);
    private final JSpinner concurrency = new JSpinner(new SpinnerNumberModel(2, 1, 16, 1));

    // Monitor
    private final JComboBox<String> monitorPort = new JComboBox<>();
    private final JComboBox<Integer> baud = new JComboBox<>(
            new Integer[]{9600, 19200, 38400, 57600, 115200, 230400, 250000});
    private final JComboBox<String> deviceFilter = new JComboBox<>();
    private final JTextField search = new JTextField(14);
    private final JTextArea logArea = new JTextArea();
    private final PlotPanel plot;
    private final JTextField sendText = new JTextField(26);
    private final JComboBox<SerialSession.LineEnding> ending = new JComboBox<>(SerialSession.LineEnding.values());
    private final JCheckBox hex = new JCheckBox("Hex");
    private final JComboBox<String> commands = new JComboBox<>();
    private final javax.swing.Timer ticker;

    // Build
    private final JTextField sketchField = new JTextField(36);
    private final JTextField fqbnField = new JTextField(28);
    private final JTextField newSketchName = new JTextField(14);
    private final JTextArea buildOut = new JTextArea(8, 60);
    private final DefaultListModel<String> diagModel = new DefaultListModel<>();
    private final JList<String> diagList = new JList<>(diagModel);
    private final DefaultListModel<String> profileModel = new DefaultListModel<>();
    private final JList<String> profileList = new JList<>(profileModel);
    private final JTextField profileName = new JTextField(12);
    private final JTextField profileFqbn = new JTextField(24);
    private final JTextField coreSpec = new JTextField(18);
    private final JTextField libSpec = new JTextField(18);
    private final JTextArea libOut = new JTextArea(8, 60);

    // History
    private final DefaultTableModel historyModel = readOnly("Time", "Board type", "Sketch", "Device", "File");
    private final JTable historyTable = new JTable(historyModel);

    // Tests
    private final JTextField passMarker = new JTextField("PASS", 10);
    private final JTextField failMarker = new JTextField("FAIL", 10);
    private final JTextField timeoutSeconds = new JTextField("30", 5);
    private final DefaultTableModel testModel = readOnly("Board", "Port", "Result", "Evidence");
    private final JTable testTable = new JTable(testModel);

    public MainWindow(App app) {
        super(TITLE);
        this.app = app;
        this.plot = new PlotPanel(app.plot);
        this.ticker = new javax.swing.Timer(400, e -> renderLog());
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                app.hub.closeAll();
                dispose();
                System.exit(0);
            }
        });
        monitorPort.addActionListener(e -> refreshCommands());
        tabs.addTab("Boards & Flash", boardsTab());
        tabs.addTab("Monitor", monitorTab());
        tabs.addTab("Build", buildTab());
        tabs.addTab("History", historyTab());
        tabs.addTab("Tests", testsTab());
        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(tabs, BorderLayout.CENTER);
        getContentPane().add(status, BorderLayout.SOUTH);
        setSize(1240, 820);
        setLocationRelativeTo(null);
        ticker.start();
        background("startup", () -> {
            boolean cli = app.cli.available();
            Path root = app.projectRoot();
            ui(() -> status.setText((cli ? "arduino-cli ready" : "arduino-cli not found. Run bundle/fetch-arduino-cli or put it on PATH")
                    + "   |   " + (root == null ? "No project open" : "Project: " + root)));
        });
        refreshPorts();
        loadHistory();
        refreshProfiles();
    }

    // ----- Boards & Flash -----

    private JPanel boardsTab() {
        portTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        planTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        portTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) nameSelected();
            }
        });
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(button("Refresh", e -> refreshPorts()));
        top.add(button("Nickname…", e -> nameSelected()));
        top.add(button("Set board type…", e -> setBoardType()));
        top.add(button("Add to plan…", e -> addToPlan()));

        JPanel planBar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        planBar.add(button("Remove from plan", e -> removeFromPlan()));
        planBar.add(button("Preview", e -> previewPlan()));
        planBar.add(new JLabel("Concurrent uploads:"));
        planBar.add(concurrency);
        planBar.add(button("Flash", e -> flashPlan(false)));
        planBar.add(button("Retry failed only", e -> flashPlan(true)));

        JPanel center = new JPanel(new BorderLayout(4, 4));
        center.add(new JLabel("Detected boards (double-click to nickname)"), BorderLayout.NORTH);
        center.add(new JScrollPane(portTable), BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout(4, 4));
        bottom.add(new JLabel("Flash plan"), BorderLayout.NORTH);
        bottom.add(new JScrollPane(planTable), BorderLayout.CENTER);
        bottom.add(planBar, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, center, bottom);
        split.setResizeWeight(0.5);
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.add(top, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        return root;
    }

    private void refreshPorts() {
        background("list boards", () -> {
            List<Boards.Port> list = app.watch.list();
            ui(() -> {
                ports.clear();
                ports.addAll(list);
                fillPortTable();
                fillMonitorPorts();
                status.setText(list.size() + " port(s) detected");
            });
        });
    }

    private void fillPortTable() {
        portModel.setRowCount(0);
        for (Boards.Port p : ports) {
            String fqbn = app.devices.fqbnFor(p);
            portModel.addRow(new Object[]{app.devices.nameFor(p), p.boardName(), p.address(),
                    p.serialNumber() == null ? "-" : p.serialNumber(), fqbn == null ? "unknown" : fqbn});
        }
    }

    private void fillMonitorPorts() {
        Object selected = monitorPort.getSelectedItem();
        monitorPort.removeAllItems();
        for (Boards.Port p : ports) monitorPort.addItem(p.address());
        if (selected != null) monitorPort.setSelectedItem(selected);
    }

    private Boards.Port selectedPort() {
        int row = portTable.getSelectedRow();
        return row < 0 || row >= ports.size() ? null : ports.get(row);
    }

    private Boards.Port portAt(String address) {
        if (address == null) return null;
        for (Boards.Port p : ports) if (p.address().equals(address)) return p;
        return null;
    }

    private void nameSelected() {
        Boards.Port p = selectedPort();
        if (p == null) {
            info("Select a board first.");
            return;
        }
        String value = JOptionPane.showInputDialog(this, "Nickname for the board on " + p.address()
                + " (for example Sensor A or Display):", app.devices.nameFor(p));
        if (value == null) return;
        background("set nickname", () -> {
            app.devices.setNickname(p.deviceKey(), value);
            ui(() -> {
                fillPortTable();
                for (PlanRow r : plan) if (r.a.deviceKey().equals(p.deviceKey())) r.a = renamed(r.a, value);
                refreshPlan();
            });
        });
    }

    private static Flash.Assignment renamed(Flash.Assignment a, String name) {
        return new Flash.Assignment(a.deviceKey(), name.isBlank() ? a.name() : name.strip(), a.address(),
                a.fqbn(), a.source(), a.path());
    }

    private void setBoardType() {
        Boards.Port p = selectedPort();
        if (p == null) {
            info("Select a board first.");
            return;
        }
        String current = app.devices.fqbnFor(p);
        String value = JOptionPane.showInputDialog(this,
                "Board type (FQBN) for the board on " + p.address() + ", for example arduino:avr:uno:",
                current == null ? "" : current);
        if (value == null) return;
        background("set board type", () -> {
            app.devices.setFqbn(p.deviceKey(), value);
            ui(this::fillPortTable);
        });
    }

    private void addToPlan() {
        Boards.Port p = selectedPort();
        if (p == null) {
            info("Select a board first.");
            return;
        }
        String fqbn = app.devices.fqbnFor(p);
        if (fqbn == null) {
            info("This board's type is unknown. Set the board type first.");
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("Sketch (.ino) or firmware (.bin, .hex, .uf2)",
                "ino", "bin", "hex", "uf2"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path file = fc.getSelectedFile().toPath().toAbsolutePath();
        Flash.Source source = file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ino")
                ? Flash.Source.SKETCH : Flash.Source.PREBUILT;
        plan.add(new PlanRow(new Flash.Assignment(p.deviceKey(), app.devices.nameFor(p), p.address(), fqbn, source, file)));
        refreshPlan();
    }

    private void removeFromPlan() {
        int row = planTable.getSelectedRow();
        if (row >= 0 && row < plan.size()) {
            plan.remove(row);
            refreshPlan();
        }
    }

    private void refreshPlan() {
        planModel.setRowCount(0);
        for (PlanRow r : plan) {
            planModel.addRow(new Object[]{r.a.name(), r.a.address(), r.a.fqbn(), r.a.sourceText(), r.state, r.detail});
        }
    }

    private List<Flash.Assignment> planAssignments() {
        List<Flash.Assignment> out = new ArrayList<>();
        for (PlanRow r : plan) out.add(r.a);
        return out;
    }

    private void previewPlan() {
        List<Flash.Assignment> a = planAssignments();
        if (a.isEmpty()) {
            info("The plan is empty. Add boards first.");
            return;
        }
        try {
            Flash.validate(a);
        } catch (IllegalArgumentException e) {
            error(e.getMessage());
            return;
        }
        JTextArea area = new JTextArea(Flash.preview(a), 16, 84);
        area.setEditable(false);
        area.setFont(MONO);
        JOptionPane.showMessageDialog(this, new JScrollPane(area), "Flash preview", JOptionPane.INFORMATION_MESSAGE);
    }

    private void flashPlan(boolean retryOnly) {
        List<PlanRow> rows = new ArrayList<>();
        for (PlanRow r : plan) if (!retryOnly || "failed".equals(r.state)) rows.add(r);
        if (rows.isEmpty()) {
            info(retryOnly ? "Nothing failed, so there is nothing to retry." : "Add boards to the plan first.");
            return;
        }
        List<Flash.Assignment> assignments = new ArrayList<>();
        for (PlanRow r : rows) assignments.add(r.a);
        try {
            Flash.validate(assignments);
        } catch (IllegalArgumentException e) {
            error(e.getMessage());
            return;
        }
        int n = (Integer) concurrency.getValue();
        background("flash", () -> {
            List<Flash.Result> results = app.flasher.flash(assignments, n, retryOnly, this::progress, this::chooseBoard);
            ui(() -> {
                applyResults(results);
                long ok = results.stream().filter(Flash.Result::ok).count();
                status.setText("Flash finished: " + ok + " ok, " + (results.size() - ok) + " failed");
            });
        });
    }

    /** Called from flashing threads. Updates the plan row for the board. */
    private void progress(Flash.Assignment a, String state, String detail) {
        ui(() -> {
            for (PlanRow r : plan) {
                if (r.a.deviceKey().equals(a.deviceKey())) {
                    r.state = state;
                    r.detail = detail;
                }
            }
            refreshPlan();
        });
    }

    private void applyResults(List<Flash.Result> results) {
        for (Flash.Result res : results) {
            for (PlanRow row : plan) {
                if (row.a.deviceKey().equals(res.assignment().deviceKey())) {
                    row.a = row.a.withAddress(res.address());
                    row.state = res.ok() ? "done" : "failed";
                    row.detail = res.detail();
                }
            }
        }
        refreshPlan();
    }

    /** Asks the user to pick one board when several could be the one just flashed. */
    private Boards.Port chooseBoard(List<Boards.Port> candidates) {
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < labels.length; i++) {
            Boards.Port p = candidates.get(i);
            labels[i] = p.address() + "   " + p.boardName() + "   serial " + (p.serialNumber() == null ? "-" : p.serialNumber());
        }
        AtomicReference<Boards.Port> pick = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                Object sel = JOptionPane.showInputDialog(this,
                        "More than one board could be the one that was just flashed. Pick the right one:",
                        "Pick the board", JOptionPane.QUESTION_MESSAGE, null, labels, labels[0]);
                for (int i = 0; i < labels.length; i++) {
                    if (labels[i].equals(sel)) pick.set(candidates.get(i));
                }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            return null;
        }
        return pick.get();
    }

    // ----- Monitor -----

    private JPanel monitorTab() {
        logArea.setEditable(false);
        logArea.setFont(MONO);
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("Port:"));
        top.add(monitorPort);
        top.add(new JLabel("Baud:"));
        top.add(baud);
        top.add(button("Open", e -> openMonitor()));
        top.add(button("Close", e -> closeMonitor()));
        top.add(new JLabel("Show:"));
        top.add(deviceFilter);
        top.add(new JLabel("Search:"));
        top.add(search);
        top.add(button("Export…", e -> exportLog()));
        top.add(button("Clear", e -> {
            app.logs.clear();
            app.plot.clear();
        }));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(logArea), plot);
        split.setResizeWeight(0.7);
        JPanel send = new JPanel(new FlowLayout(FlowLayout.LEFT));
        send.add(sendText);
        send.add(new JLabel("End:"));
        send.add(ending);
        send.add(hex);
        send.add(button("Send", e -> sendInput()));
        send.add(new JLabel("Saved for this board:"));
        send.add(commands);
        send.add(button("Use", e -> useCommand()));
        send.add(button("Save", e -> saveCommand()));
        send.add(button("Delete", e -> deleteCommand()));
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.add(top, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(send, BorderLayout.SOUTH);
        return root;
    }

    private void openMonitor() {
        String addr = (String) monitorPort.getSelectedItem();
        if (addr == null) {
            info("Refresh the boards and pick a port first.");
            return;
        }
        Boards.Port p = portAt(addr);
        String label = p == null ? addr : app.devices.nameFor(p);
        int rate = (Integer) baud.getSelectedItem();
        background("open monitor", () -> {
            app.hub.open(addr, label, rate);
            ui(() -> status.setText("Monitor open on " + addr + " at " + rate));
        });
    }

    private void closeMonitor() {
        String addr = (String) monitorPort.getSelectedItem();
        if (addr == null) return;
        background("close monitor", () -> app.hub.close(addr));
    }

    private SerialSession session(String addr) {
        if (addr == null) return null;
        for (SerialSession s : app.hub.sessions()) if (s.address().equals(addr)) return s;
        return null;
    }

    private void sendInput() {
        String addr = (String) monitorPort.getSelectedItem();
        SerialSession s = session(addr);
        if (s == null) {
            info("Open the monitor for this port first.");
            return;
        }
        String text = sendText.getText();
        SerialSession.LineEnding eol = (SerialSession.LineEnding) ending.getSelectedItem();
        boolean asHex = hex.isSelected();
        background("send", () -> {
            byte[] bytes = asHex ? SerialSession.parseHex(text) : (text + eol.text).getBytes(StandardCharsets.UTF_8);
            s.send(bytes);
        });
    }

    private String currentDeviceKey() {
        Boards.Port p = portAt((String) monitorPort.getSelectedItem());
        return p == null ? null : p.deviceKey();
    }

    private void refreshCommands() {
        commands.removeAllItems();
        String key = currentDeviceKey();
        if (key == null) return;
        DeviceStore.Device d = app.devices.find(key);
        if (d != null) for (String c : d.commands) commands.addItem(c);
    }

    private void useCommand() {
        Object c = commands.getSelectedItem();
        if (c != null) sendText.setText(c.toString());
    }

    private void saveCommand() {
        String key = currentDeviceKey();
        String text = sendText.getText().strip();
        if (key == null || text.isEmpty()) {
            info("Pick a port and type a command first.");
            return;
        }
        background("save command", () -> {
            app.devices.addCommand(key, text);
            ui(this::refreshCommands);
        });
    }

    private void deleteCommand() {
        String key = currentDeviceKey();
        int index = commands.getSelectedIndex();
        if (key == null || index < 0) return;
        background("delete command", () -> {
            app.devices.removeCommand(key, index);
            ui(this::refreshCommands);
        });
    }

    private void exportLog() {
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("serial-log.txt"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path file = fc.getSelectedFile().toPath();
        String label = selectedLabel();
        String text = search.getText();
        background("export log", () -> {
            List<LogStore.Line> lines = LogStore.filter(app.logs.all(), label, text);
            LogStore.export(file, lines);
            ui(() -> status.setText("Saved " + lines.size() + " line(s) to " + file));
        });
    }

    private String selectedLabel() {
        Object s = deviceFilter.getSelectedItem();
        return s instanceof String str && !str.equals("All boards") ? str : null;
    }

    /** Redraws the combined log and plot from the log store, only when something changed. */
    private void renderLog() {
        String label = selectedLabel();
        String key = label + "|" + search.getText();
        long version = app.logs.version();
        if (version == renderVersion && key.equals(renderKey)) {
            plot.repaint();
            return;
        }
        renderVersion = version;
        renderKey = key;
        List<LogStore.Line> all = app.logs.all();
        Set<String> labels = new LinkedHashSet<>();
        for (LogStore.Line l : all) labels.add(l.label());
        if (!labels.equals(knownLabels)) {
            knownLabels.clear();
            knownLabels.addAll(labels);
            Object sel = deviceFilter.getSelectedItem();
            deviceFilter.removeAllItems();
            deviceFilter.addItem("All boards");
            for (String s : labels) deviceFilter.addItem(s);
            if (sel != null) deviceFilter.setSelectedItem(sel);
        }
        List<LogStore.Line> lines = LogStore.filter(all, label, search.getText());
        int from = Math.max(0, lines.size() - 2000);
        StringBuilder b = new StringBuilder();
        for (LogStore.Line l : lines.subList(from, lines.size())) b.append(LogStore.format(l)).append('\n');
        logArea.setText(b.toString());
        logArea.setCaretPosition(logArea.getDocument().getLength());
        plot.repaint();
    }

    // ----- Build -----

    private JPanel buildTab() {
        buildOut.setEditable(false);
        buildOut.setFont(MONO);
        libOut.setEditable(false);
        libOut.setFont(MONO);
        diagList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) openDiagnostic();
            }
        });
        JPanel form = new JPanel(new GridLayout(0, 1, 4, 4));
        form.add(row(new JLabel("Sketch (.ino):"), sketchField, button("Browse…", e -> browseSketch()),
                new JLabel("New:"), newSketchName, button("Create sketch…", e -> createSketch())));
        form.add(row(new JLabel("Board type (FQBN):"), fqbnField, button("From selected port", e -> fqbnFromPort()),
                button("Compile", e -> compile()), button("Upload to selected port", e -> uploadSketch())));
        form.add(row(new JLabel("Profile name:"), profileName, new JLabel("FQBN:"), profileFqbn,
                button("Add profile", e -> addProfile()), button("Remove profile", e -> removeProfile()),
                button("Compare profiles", e -> compareProfiles())));
        form.add(row(new JLabel("Core:"), coreSpec, button("Install core", e -> installCore()),
                button("List cores", e -> listCores()), new JLabel("Library:"), libSpec,
                button("Install library", e -> installLibrary()), button("List libraries", e -> listLibraries())));
        form.add(row(button("Apply project pins", e -> applyPins()), button("Show sketch dependencies", e -> showIncludes())));

        JPanel center = new JPanel(new BorderLayout(6, 6));
        center.add(new JLabel("Build output"), BorderLayout.NORTH);
        center.add(new JScrollPane(buildOut), BorderLayout.CENTER);
        JPanel east = new JPanel(new BorderLayout(4, 4));
        east.add(new JLabel("Problems (double-click to open)"), BorderLayout.NORTH);
        east.add(new JScrollPane(diagList), BorderLayout.CENTER);
        east.add(new JScrollPane(profileList), BorderLayout.SOUTH);
        east.setPreferredSize(new Dimension(380, 300));
        JPanel south = new JPanel(new BorderLayout(4, 4));
        south.add(new JLabel("Cores, libraries and pins"), BorderLayout.NORTH);
        south.add(new JScrollPane(libOut), BorderLayout.CENTER);
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.add(form, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(east, BorderLayout.EAST);
        root.add(south, BorderLayout.SOUTH);
        return root;
    }

    private static JPanel row(java.awt.Component... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        for (java.awt.Component c : parts) p.add(c);
        return p;
    }

    private void browseSketch() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("Arduino sketch (.ino)", "ino"));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            sketchField.setText(fc.getSelectedFile().getAbsolutePath());
        }
    }

    private void createSketch() {
        String name = newSketchName.getText().strip();
        if (!name.matches("[A-Za-z][A-Za-z0-9_]*")) {
            info("Sketch names start with a letter and use only letters, digits and underscores.");
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path dir = fc.getSelectedFile().toPath().resolve(name);
        Path ino = dir.resolve(name + ".ino");
        background("create sketch", () -> {
            if (Files.exists(ino)) throw new IllegalStateException(ino + " already exists");
            FileIo.write(ino, "void setup() {\n  // put setup code here, to run once\n}\n\nvoid loop() {\n  // put main code here, to run repeatedly\n}\n");
            ui(() -> {
                sketchField.setText(ino.toAbsolutePath().toString());
                status.setText("Created " + ino);
            });
        });
    }

    private void fqbnFromPort() {
        Boards.Port p = selectedPort();
        if (p == null) {
            info("Select a board in the Boards tab first.");
            return;
        }
        String fqbn = app.devices.fqbnFor(p);
        fqbnField.setText(fqbn == null ? "" : fqbn);
    }

    private Path sketchPath() {
        String text = sketchField.getText().strip();
        if (text.isEmpty()) {
            info("Choose a sketch (.ino) first.");
            return null;
        }
        Path p = Path.of(text).toAbsolutePath();
        if (!Files.isRegularFile(p)) {
            error("Sketch not found: " + p);
            return null;
        }
        return p;
    }

    private void compile() {
        Path sketch = sketchPath();
        String fqbn = fqbnField.getText().strip();
        if (sketch == null) return;
        if (fqbn.isEmpty()) {
            info("Enter a board type (FQBN), for example arduino:avr:uno.");
            return;
        }
        background("compile", () -> {
            Path build = app.dataDir.resolve("builds").resolve("manual");
            Cli.Result r = app.cli.run(List.of("compile", "-b", fqbn, "--build-path", build.toString(),
                    sketch.getParent().toString()), Duration.ofMinutes(15));
            String all = r.stdout() + "\n" + r.stderr();
            BuildReport.Usage usage = BuildReport.usage(all);
            List<BuildReport.Diagnostic> found = BuildReport.diagnostics(all);
            ui(() -> showBuild((r.ok() ? "Compile OK" : "Compile FAILED") + " for " + fqbn, usage, found,
                    r.ok() ? "" : r.summary(), sketch.getParent()));
        });
    }

    private void showBuild(String title, BuildReport.Usage usage, List<BuildReport.Diagnostic> found,
                           String failure, Path base) {
        StringBuilder b = new StringBuilder(title).append('\n');
        if (usage.flashUsed() >= 0) {
            b.append(String.format(Locale.ROOT, "Flash: %d of %d bytes%n", usage.flashUsed(), usage.flashMax()));
        }
        if (usage.ramUsed() >= 0) {
            b.append(usage.ramMax() >= 0
                    ? String.format(Locale.ROOT, "RAM: %d of %d bytes%n", usage.ramUsed(), usage.ramMax())
                    : String.format(Locale.ROOT, "RAM: %d bytes%n", usage.ramUsed()));
        }
        if (!failure.isBlank()) b.append('\n').append(failure).append('\n');
        buildOut.setText(b.toString());
        diags.clear();
        diags.addAll(found);
        diagBase = base;
        diagModel.clear();
        for (BuildReport.Diagnostic d : found) diagModel.addElement(d.format());
    }

    private void openDiagnostic() {
        int i = diagList.getSelectedIndex();
        if (i < 0 || i >= diags.size() || diagBase == null) return;
        Path f = Path.of(diags.get(i).file());
        if (!f.isAbsolute()) f = diagBase.resolve(f);
        app.openFile(f.toAbsolutePath());
    }

    private void uploadSketch() {
        Path sketch = sketchPath();
        if (sketch == null) return;
        Boards.Port p = selectedPort();
        if (p == null) {
            info("Select the target board in the Boards tab first.");
            return;
        }
        String fqbn = fqbnField.getText().strip();
        if (fqbn.isEmpty()) {
            info("Enter a board type (FQBN) first.");
            return;
        }
        Flash.Assignment a = new Flash.Assignment(p.deviceKey(), app.devices.nameFor(p), p.address(), fqbn,
                Flash.Source.SKETCH, sketch);
        background("upload", () -> {
            List<Flash.Result> results = app.flasher.flash(List.of(a), 1, false, this::progress, this::chooseBoard);
            Flash.Result r = results.get(0);
            ui(() -> {
                applyResults(results);
                buildOut.setText(r.ok() ? "Upload OK to " + r.address() : "Upload failed:\n" + r.detail());
            });
        });
    }

    private void addProfile() {
        String name = profileName.getText().strip();
        String fqbn = profileFqbn.getText().strip();
        if (name.isEmpty() || fqbn.isEmpty()) {
            info("Enter a profile name and its FQBN.");
            return;
        }
        background("save profile", () -> {
            app.profiles.add(name, fqbn);
            ui(this::refreshProfiles);
        });
    }

    private void removeProfile() {
        int i = profileList.getSelectedIndex();
        if (i < 0) return;
        List<Profiles.Profile> list = app.profiles.list();
        if (i >= list.size()) return;
        String name = list.get(i).name();
        background("remove profile", () -> {
            app.profiles.remove(name);
            ui(this::refreshProfiles);
        });
    }

    private void refreshProfiles() {
        profileModel.clear();
        for (Profiles.Profile p : app.profiles.list()) profileModel.addElement(p.name() + "  (" + p.fqbn() + ")");
    }

    private void compareProfiles() {
        Path sketch = sketchPath();
        if (sketch == null) return;
        List<Profiles.Profile> list = app.profiles.list();
        if (list.isEmpty()) {
            info("Add at least one profile first.");
            return;
        }
        background("compare profiles", () -> {
            List<BuildMatrix.Row> rows = BuildMatrix.run(app.cli, sketch, app.dataDir.resolve("builds"), list);
            StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "%-18s %-30s %-22s %-18s %s%n",
                    "Profile", "Board", "Flash", "RAM", "Result"));
            for (BuildMatrix.Row r : rows) {
                BuildReport.Usage u = r.usage();
                b.append(String.format(Locale.ROOT, "%-18s %-30s %-22s %-18s %s%n", r.profile(), r.fqbn(),
                        u.flashUsed() >= 0 ? u.flashUsed() + " / " + u.flashMax() : "-",
                        u.ramUsed() >= 0 ? u.ramUsed() + (u.ramMax() >= 0 ? " / " + u.ramMax() : "") : "-",
                        r.ok() ? "OK" : "FAILED: " + r.error()));
            }
            ui(() -> buildOut.setText(b.toString()));
        });
    }

    private void installCore() {
        String spec = coreSpec.getText().strip();
        if (spec.isEmpty()) return;
        background("install core", () -> {
            Cli.Result r = app.libraries.installCore(spec);
            ui(() -> libOut.setText((r.ok() ? "Installed " : "Install failed: ") + spec + "\n" + (r.ok() ? r.stdout() : r.summary())));
        });
    }

    private void listCores() {
        background("list cores", () -> {
            Cli.Result r = app.libraries.coreList();
            ui(() -> libOut.setText(r.ok() ? r.stdout() : r.summary()));
        });
    }

    private void installLibrary() {
        String spec = libSpec.getText().strip();
        if (spec.isEmpty()) return;
        background("install library", () -> {
            Cli.Result r = app.libraries.installLibrary(spec);
            ui(() -> libOut.setText((r.ok() ? "Installed " : "Install failed: ") + spec + "\n" + (r.ok() ? r.stdout() : r.summary())));
        });
    }

    private void listLibraries() {
        background("list libraries", () -> {
            Cli.Result r = app.libraries.libList();
            ui(() -> libOut.setText(r.ok() ? r.stdout() : r.summary()));
        });
    }

    private void applyPins() {
        Path sketch = sketchPath();
        if (sketch == null) return;
        background("apply pins", () -> {
            List<String> lines = app.libraries.applyPins(sketch.getParent());
            ui(() -> libOut.setText(String.join("\n", lines)));
        });
    }

    private void showIncludes() {
        Path sketch = sketchPath();
        if (sketch == null) return;
        background("sketch dependencies", () -> {
            List<String> headers = new ArrayList<>(Libraries.includes(sketch.getParent()));
            Cli.Result installed = app.libraries.libList();
            StringBuilder b = new StringBuilder("Headers this sketch includes:\n");
            for (String h : headers) b.append("  ").append(h).append('\n');
            if (headers.isEmpty()) b.append("  (none)\n");
            b.append("\nInstalled libraries (match each header to a library name):\n");
            b.append(installed.ok() ? installed.stdout() : installed.summary());
            String text = b.toString();
            ui(() -> libOut.setText(text));
        });
    }

    // ----- History -----

    private JPanel historyTab() {
        historyTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(button("Refresh", e -> loadHistory()));
        top.add(button("Reflash selected to a port…", e -> reflashSelected()));
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.add(top, BorderLayout.NORTH);
        root.add(new JScrollPane(historyTable), BorderLayout.CENTER);
        root.add(new JLabel("Each upload saves its firmware here. Reflash a known-good build to any board."), BorderLayout.SOUTH);
        return root;
    }

    private void loadHistory() {
        historyRows.clear();
        historyRows.addAll(app.history.list());
        historyModel.setRowCount(0);
        for (History.Entry e : historyRows) {
            historyModel.addRow(new Object[]{Instant.ofEpochMilli(e.epochMillis()).toString(), e.fqbn(), e.sketch(),
                    e.deviceKey(), e.file()});
        }
    }

    private void reflashSelected() {
        int row = historyTable.getSelectedRow();
        if (row < 0 || row >= historyRows.size()) {
            info("Pick a firmware build first.");
            return;
        }
        History.Entry entry = historyRows.get(row);
        Boards.Port target = selectedPort();
        if (target == null) {
            if (ports.isEmpty()) {
                info("No boards detected. Refresh the Boards tab first.");
                return;
            }
            target = chooseBoard(ports);
            if (target == null) return;
        }
        Flash.Assignment a = new Flash.Assignment(target.deviceKey(), app.devices.nameFor(target), target.address(),
                entry.fqbn(), Flash.Source.PREBUILT, app.history.fileOf(entry));
        background("reflash", () -> {
            List<Flash.Result> results = app.flasher.flash(List.of(a), 1, false, this::progress, this::chooseBoard);
            Flash.Result r = results.get(0);
            ui(() -> status.setText(r.ok() ? "Reflashed to " + r.address() : "Reflash failed: " + r.detail()));
        });
    }

    // ----- Tests -----

    private JPanel testsTab() {
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("Pass marker:"));
        top.add(passMarker);
        top.add(new JLabel("Fail marker:"));
        top.add(failMarker);
        top.add(new JLabel("Timeout (s):"));
        top.add(timeoutSeconds);
        top.add(button("Run on all boards in the plan", e -> runTests()));
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.add(top, BorderLayout.NORTH);
        root.add(new JScrollPane(testTable), BorderLayout.CENTER);
        root.add(new JLabel("Flashes the plan, then watches each board's serial output for a marker. Results are saved as JSON."),
                BorderLayout.SOUTH);
        return root;
    }

    private void runTests() {
        List<Flash.Assignment> a = planAssignments();
        if (a.isEmpty()) {
            info("Add boards to the plan first.");
            return;
        }
        try {
            Flash.validate(a);
        } catch (IllegalArgumentException e) {
            error(e.getMessage());
            return;
        }
        int seconds;
        try {
            seconds = Integer.parseInt(timeoutSeconds.getText().strip());
        } catch (NumberFormatException e) {
            info("Timeout must be a whole number of seconds.");
            return;
        }
        String pass = passMarker.getText();
        String fail = failMarker.getText();
        int n = (Integer) concurrency.getValue();
        Duration timeout = Duration.ofSeconds(Math.max(1, seconds));
        status.setText("Running hardware tests...");
        background("hardware tests", () -> {
            List<HilTests.Verdict> results = HilTests.run(a, app.flasher, app.cli, this::chooseBoard, pass, fail,
                    timeout, n, this::progress);
            Path out = app.dataDir.resolve("hil").resolve("results-" + System.currentTimeMillis() + ".json");
            HilTests.save(out, results);
            ui(() -> {
                verdicts.clear();
                verdicts.addAll(results);
                testModel.setRowCount(0);
                for (HilTests.Verdict v : verdicts) {
                    testModel.addRow(new Object[]{v.device(), v.address(), v.result(), v.evidence()});
                }
                status.setText("Hardware tests done. Saved " + out);
            });
        });
    }

    // ----- Helpers -----

    private void background(String what, ThrowingRunnable task) {
        Thread t = new Thread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                ui(() -> {
                    status.setText(what + " failed");
                    error(what + " failed:\n" + e.getMessage());
                });
            }
        }, "arduino-" + what.replace(' ', '-'));
        t.setDaemon(true);
        t.start();
    }

    private static void ui(Runnable r) {
        SwingUtilities.invokeLater(r);
    }

    private void info(String message) {
        JOptionPane.showMessageDialog(this, message, TITLE, JOptionPane.INFORMATION_MESSAGE);
    }

    private void error(String message) {
        JOptionPane.showMessageDialog(this, message, TITLE, JOptionPane.ERROR_MESSAGE);
    }

    private static JButton button(String text, ActionListener listener) {
        JButton b = new JButton(text);
        b.addActionListener(listener);
        return b;
    }

    private static DefaultTableModel readOnly(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    /** Draws the numeric series from the plotter. */
    private static final class PlotPanel extends JPanel {
        private final Plotter.Model model;

        PlotPanel(Plotter.Model model) {
            this.model = model;
            setPreferredSize(new Dimension(340, 260));
            setBackground(Color.WHITE);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Map<String, List<Double>> data = model.snapshot();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int y = 8;
                int i = 0;
                for (String name : data.keySet()) {
                    g2.setColor(PALETTE[i % PALETTE.length]);
                    g2.fillRect(8, y, 10, 10);
                    g2.setColor(Color.DARK_GRAY);
                    g2.drawString(name, 24, y + 10);
                    y += 16;
                    i++;
                }
                int top = Math.max(y + 8, 30);
                int left = 40;
                int right = getWidth() - 10;
                int bottom = getHeight() - 12;
                if (data.isEmpty() || right <= left || bottom <= top) {
                    g2.setColor(Color.GRAY);
                    g2.drawString("No numeric serial output yet", 40, 40);
                    return;
                }
                double min = Double.MAX_VALUE;
                double max = -Double.MAX_VALUE;
                int longest = 2;
                for (List<Double> s : data.values()) {
                    longest = Math.max(longest, s.size());
                    for (double v : s) {
                        min = Math.min(min, v);
                        max = Math.max(max, v);
                    }
                }
                if (max - min < 1e-9) max = min + 1;
                g2.setColor(new Color(0xcccccc));
                g2.drawRect(left, top, right - left, bottom - top);
                g2.setColor(Color.GRAY);
                g2.drawString(fmt(max), 2, top + 10);
                g2.drawString(fmt(min), 2, bottom);
                int idx = 0;
                for (List<Double> s : data.values()) {
                    g2.setColor(PALETTE[idx % PALETTE.length]);
                    idx++;
                    for (int k = 1; k < s.size(); k++) {
                        int x1 = left + (int) ((k - 1) * (right - left) / (double) (longest - 1));
                        int x2 = left + (int) (k * (right - left) / (double) (longest - 1));
                        int y1 = bottom - (int) ((s.get(k - 1) - min) / (max - min) * (bottom - top));
                        int y2 = bottom - (int) ((s.get(k) - min) / (max - min) * (bottom - top));
                        g2.drawLine(x1, y1, x2, y2);
                    }
                }
            } finally {
                g2.dispose();
            }
        }

        private static String fmt(double v) {
            return String.format(Locale.ROOT, "%.2f", v);
        }
    }
}
