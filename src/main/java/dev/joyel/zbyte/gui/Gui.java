package dev.joyel.zbyte.gui;

import dev.joyel.zbyte.Main;
import dev.joyel.zbyte.trace.Recovery;
import dev.joyel.zbyte.trace.TraceAgent;
import dev.joyel.zbyte.transformers.DelegatingTransformer;
import dev.joyel.zbyte.transformers.Transformer;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.*;
import java.lang.reflect.Modifier;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class Gui {

    private static final String PACKAGE = "dev/joyel/zbyte/transformers/";
    private static final int MAX_LOG_CHARS = 500_000;

    private final JFrame frame = new JFrame("ZByte");
    private final JTextField input = new JTextField();
    private final JTextField output = new JTextField();
    private final JTextArea classpath = new JTextArea(3, 40);
    private final JTextArea transformers = new JTextArea(8, 40);
    private final JCheckBox patchAsm = new JCheckBox("Patch ASM crashers");
    private final JCheckBox sandbox = new JCheckBox("Sandbox", true);
    private final JTextArea log = new JTextArea(12, 40);
    private final JButton detect = new JButton("Detect");
    private final JButton run = new JButton("Deobfuscate");
    private final JButton stop = new JButton("Stop");
    private final JLabel status = new JLabel("Ready");
    private final JButton trace = new JButton("Trace run");

    private Process process;
    private Map<String, Object> loaded = Map.of();
    private Path directory = Path.of("").toAbsolutePath();

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Appearance.applyTheme();
            new Gui().show();
        });
    }

    private void show() {
        classpath.setToolTipText("Optional: one library jar or folder per line (for example rt.jar)");
        transformers.setToolTipText("One per line, applied from top to bottom. Indent options under a \"name:\" line.");
        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, log.getFont().getSize()));
        stop.setEnabled(false);

        JComboBox<String> available = new JComboBox<>(findTransformers().toArray(String[]::new));
        JButton add = new JButton("Add");
        add.addActionListener(e -> {
            if (available.getSelectedItem() != null) {
                appendLine(transformers, (String) available.getSelectedItem());
            }
        });

        JButton browseInput = new JButton("Browse");
        browseInput.addActionListener(e -> {
            JFileChooser chooser = chooser();
            if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                String path = chooser.getSelectedFile().getAbsolutePath();
                input.setText(path);
                if (output.getText().isBlank()) {
                    output.setText(path.replaceFirst("(?i)(\\.jar)?$", "-deobf.jar"));
                }
            }
        });
        JButton browseOutput = new JButton("Browse");
        browseOutput.addActionListener(e -> {
            JFileChooser chooser = chooser();
            if (chooser.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) {
                output.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        JButton addLibraries = new JButton("Add jars");
        addLibraries.addActionListener(e -> {
            JFileChooser chooser = chooser();
            chooser.setMultiSelectionEnabled(true);
            if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                for (File file : chooser.getSelectedFiles()) {
                    appendLine(classpath, file.getAbsolutePath());
                }
            }
        });

        detect.addActionListener(e -> execute(true));
        run.addActionListener(e -> execute(false));
        stop.addActionListener(e -> kill());

        JPanel form = new JPanel(new GridBagLayout());
        addRow(form, 0, "Input jar", input, browseInput);
        addRow(form, 1, "Output jar", output, browseOutput);
        addRow(form, 2, "Classpath", new JScrollPane(classpath), addLibraries);
        addRow(form, 3, "Transformers", available, add);
        addRow(form, 4, "", new JScrollPane(transformers), null);

        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT));
        options.add(patchAsm);
        options.add(sandbox);

        JButton load = new JButton("Load config");
        load.addActionListener(e -> loadConfig());
        JButton save = new JButton("Save config");
        save.addActionListener(e -> saveConfig());
        JButton decompile = new JButton("Decompile");
        decompile.addActionListener(e -> new DecompilerWindow(jar(input), jar(output)).setVisible(true));
        trace.addActionListener(e -> trace());
        run.putClientProperty("FlatLaf.style", "background: $Component.accentColor; foreground: #ffffff; font: bold");

        JPanel toolbar = new JPanel(new BorderLayout());
        toolbar.add(row(FlowLayout.LEFT, load, save), BorderLayout.WEST);
        toolbar.add(row(FlowLayout.RIGHT, trace, decompile), BorderLayout.EAST);

        JPanel setup = new JPanel(new BorderLayout());
        setup.add(form, BorderLayout.NORTH);
        setup.add(options, BorderLayout.CENTER);

        JPanel actions = new JPanel(new BorderLayout());
        actions.add(status, BorderLayout.CENTER);
        actions.add(row(FlowLayout.RIGHT, detect, stop, run), BorderLayout.EAST);

        JPanel top = new JPanel(new BorderLayout());
        top.add(setup, BorderLayout.CENTER);
        top.add(actions, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, new JScrollPane(log));
        split.setBorder(null);
        split.setResizeWeight(0);

        Appearance root = new Appearance();
        root.setBorder(BorderFactory.createEmptyBorder(8, 12, 12, 12));
        root.add(toolbar, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);

        JMenuBar menu = new JMenuBar();
        menu.add(root.menu());
        frame.setJMenuBar(menu);

        root.refresh();
        frame.setContentPane(root);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        Runtime.getRuntime().addShutdownHook(new Thread(this::kill));
        frame.setSize(820, 720);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private static JPanel row(int alignment, JComponent... components) {
        JPanel panel = new JPanel(new FlowLayout(alignment));
        for (JComponent component : components) {
            panel.add(component);
        }
        return panel;
    }

    private static void addRow(JPanel form, int row, String label, Component field, Component button) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridy = row;
        constraints.insets = new Insets(4, 4, 4, 4);
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.gridx = 0;
        form.add(new JLabel(label), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        form.add(field, constraints);
        if (button != null) {
            constraints.gridx = 2;
            constraints.weightx = 0;
            form.add(button, constraints);
        }
    }

    private static void appendLine(JTextArea area, String line) {
        String text = area.getText();
        String separator = text.isEmpty() || text.endsWith("\n") ? "" : "\n";
        area.append(separator + line + "\n");
    }

    private static JFileChooser chooser() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Jar files", "jar"));
        return chooser;
    }

    private String buildConfig(boolean detectOnly) {
        return GuiConfig.merge(loaded, GuiConfig.yaml(input.getText().strip(), output.getText().strip(),
                classpath.getText().lines().map(String::strip).filter(line -> !line.isEmpty()).toList(),
                transformers.getText(), detectOnly, patchAsm.isSelected(), sandbox.isSelected()));
    }

    private void loadConfig() {
        JFileChooser chooser = configChooser();
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = chooser.getSelectedFile().toPath().toAbsolutePath();
        try {
            Map<String, Object> config = GuiConfig.read(Files.readString(file));
            GuiConfig.Form form = GuiConfig.form(config);
            loaded = config;
            directory = file.getParent();
            input.setText(form.input());
            output.setText(form.output());
            classpath.setText(String.join("\n", form.path()));
            transformers.setText(form.transformers());
            patchAsm.setSelected(form.patchAsm());
            sandbox.setSelected(form.sandbox());
            status.setText("Loaded " + file.getFileName());
        } catch (IOException | RuntimeException e) {
            showError("Could not load the config", e);
        }
    }

    private void saveConfig() {
        JFileChooser chooser = configChooser();
        chooser.setSelectedFile(directory.resolve("config.yml").toFile());
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = chooser.getSelectedFile().toPath();
        if (Files.exists(file) && JOptionPane.showConfirmDialog(frame, "Replace " + file.getFileName() + "?",
                "Save config", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            Files.writeString(file, buildConfig(false));
            status.setText("Saved " + file.getFileName());
        } catch (IOException | RuntimeException e) {
            showError("Could not save the config", e);
        }
    }

    private void showError(String title, Exception e) {
        JOptionPane.showMessageDialog(frame, e.getMessage(), title, JOptionPane.ERROR_MESSAGE);
    }

    private JFileChooser configChooser() {
        JFileChooser chooser = new JFileChooser(directory.toFile());
        chooser.setFileFilter(new FileNameExtensionFilter("YAML files", "yml", "yaml"));
        return chooser;
    }

    private Path jar(JTextField field) {
        String text = field.getText().strip();
        return text.isEmpty() ? null : directory.resolve(text);
    }

    private void trace() {
        Path jar = jar(input);
        if (jar == null || !Files.isRegularFile(jar)) {
            status.setText("Choose an existing input jar");
            return;
        }
        String arguments = JOptionPane.showInputDialog(frame,
                "Trace run EXECUTES this jar with your full permissions. The sandbox does not apply.\n"
                        + "Only continue in a disposable VM if you do not trust it.\n\n"
                        + "Program arguments (separated by spaces, can be empty):",
                "Run the jar", JOptionPane.WARNING_MESSAGE);
        if (arguments == null) {
            return;
        }
        try {
            Path agent = Path.of(TraceAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(agent)) {
                status.setText("Trace run needs ZByte started from its packaged jar");
                return;
            }
            Path results = Files.createTempDirectory(jar.getParent(), "zbyte-trace-");
            List<String> command = new ArrayList<>(List.of(java(),
                    "-javaagent:" + agent + "=" + results, "-jar", jar.toString()));
            if (!arguments.isBlank()) {
                command.addAll(List.of(arguments.strip().split("\\s+")));
            }
            start(new ProcessBuilder(command).directory(results.toFile()), () -> recover(jar, results));
        } catch (Exception e) {
            showError("Could not start the trace", e);
        }
    }

    private void recover(Path jar, Path results) {
        Path classes = results.resolve("classes");
        if (!Files.isDirectory(classes)) {
            return;
        }
        try {
            Path recovered = results.resolve("recovered.jar");
            int count = Recovery.merge(jar, classes, recovered);
            log.append("\nStrings, reflection and loaded classes: " + results.resolve("trace.txt")
                    + "\n" + count + " new or changed classes added to: " + recovered
                    + "\nUse that jar as the input to deobfuscate them.\n");
        } catch (IOException e) {
            showError("Could not build recovered.jar", e);
        }
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private void start(ProcessBuilder builder, Runnable onExit) throws IOException {
        process = builder.redirectErrorStream(true).start();
        log.setText("");
        setRunning(true);
        status.setText("Running");
        Process current = process;
        Thread reader = new Thread(() -> pump(current, onExit), "zbyte-output");
        reader.setDaemon(true);
        reader.start();
    }

    private void execute(boolean detectOnly) {
        String in = input.getText().strip();
        String out = output.getText().strip();
        if (!Files.isRegularFile(directory.resolve(in))) {
            status.setText("Choose an existing input jar");
            return;
        }
        if (!detectOnly && (out.isEmpty() || directory.resolve(out).normalize().equals(directory.resolve(in).normalize()))) {
            status.setText("Choose an output jar different from the input");
            return;
        }
        if (!detectOnly && transformers.getText().isBlank()) {
            status.setText("Add at least one transformer");
            return;
        }

        try {
            Path config = Files.createTempFile("zbyte", ".yml");
            config.toFile().deleteOnExit();
            Files.writeString(config, buildConfig(detectOnly));

            start(new ProcessBuilder(
                    java(),
                    "-Xss512m",
                    "-cp", Stream.of(System.getProperty("java.class.path").split(File.pathSeparator))
                            .map(entry -> Path.of(entry).toAbsolutePath().toString())
                            .collect(Collectors.joining(File.pathSeparator)),
                    Main.class.getName(),
                    "--config", config.toString())
                    .directory(directory.toFile()), () -> {
            });
        } catch (IOException | RuntimeException e) {
            status.setText("Could not start: " + e.getMessage());
        }
    }

    private void pump(Process current, Runnable onExit) {
        StringBuilder pending = new StringBuilder();
        try (Reader reader = new InputStreamReader(current.getInputStream(), Charset.defaultCharset())) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                synchronized (pending) {
                    boolean idle = pending.length() == 0;
                    pending.append(buffer, 0, read);
                    if (idle) {
                        SwingUtilities.invokeLater(() -> flush(pending));
                    }
                }
            }
        } catch (IOException e) {
            SwingUtilities.invokeLater(() -> log.append("Lost process output: " + e.getMessage() + "\n"));
        }
        current.onExit().thenAccept(done -> SwingUtilities.invokeLater(() -> {
            setRunning(false);
            status.setText(done.exitValue() == 0 ? "Finished" : "Failed or stopped (exit code " + done.exitValue() + ")");
            onExit.run();
        }));
    }

    private void flush(StringBuilder pending) {
        synchronized (pending) {
            log.append(pending.toString());
            pending.setLength(0);
        }
        int excess = log.getDocument().getLength() - MAX_LOG_CHARS;
        if (excess > 0) {
            log.replaceRange("", 0, excess);
        }
        log.setCaretPosition(log.getDocument().getLength());
    }

    private void setRunning(boolean running) {
        detect.setEnabled(!running);
        run.setEnabled(!running);
        trace.setEnabled(!running);
        stop.setEnabled(running);
    }

    private void kill() {
        if (process != null) {
            process.destroy();
        }
    }

    private static List<String> findTransformers() {
        try {
            Path source = Path.of(Transformer.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            List<String> names;
            if (Files.isDirectory(source)) {
                try (Stream<Path> files = Files.walk(source.resolve(PACKAGE))) {
                    names = files.map(file -> source.relativize(file).toString().replace(File.separatorChar, '/')).toList();
                }
            } else {
                try (ZipFile zip = new ZipFile(source.toFile())) {
                    names = zip.stream().map(ZipEntry::getName).toList();
                }
            }
            return names.stream()
                    .filter(name -> name.startsWith(PACKAGE) && name.endsWith(".class") && !name.contains("$"))
                    .map(name -> name.substring(0, name.length() - ".class".length()).replace('/', '.'))
                    .filter(Gui::isUsable)
                    .map(name -> name.substring(PACKAGE.length()))
                    .sorted()
                    .toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static boolean isUsable(String name) {
        try {
            Class<?> type = Class.forName(name, false, Gui.class.getClassLoader());
            return Transformer.class.isAssignableFrom(type)
                    && type != DelegatingTransformer.class
                    && !Modifier.isAbstract(type.getModifiers());
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }
}
