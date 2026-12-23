package dev.joyel.zbyte.gui;

import dev.joyel.zbyte.Main;
import dev.joyel.zbyte.transformers.DelegatingTransformer;
import dev.joyel.zbyte.transformers.Transformer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.*;
import java.lang.reflect.Modifier;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class Gui extends Application {

    private static final String PACKAGE = "dev/joyel/zbyte/transformers/";
    private static final int MAX_LOG_CHARS = 500_000;

    private final TextField input = new TextField();
    private final TextField output = new TextField();
    private final TextArea classpath = new TextArea();
    private final TextArea transformers = new TextArea();
    private final CheckBox patchAsm = new CheckBox("Patch ASM crashers");
    private final CheckBox sandbox = new CheckBox("Sandbox");
    private final TextArea log = new TextArea();
    private final Button detect = new Button("Detect");
    private final Button run = new Button("Deobfuscate");
    private final Button stop = new Button("Stop");
    private final Label status = new Label("Ready");

    private Process process;

    public static void main(String[] args) {
        launch(Gui.class, args);
    }

    @Override
    public void start(Stage stage) {
        classpath.setPromptText("Optional: one library jar or folder per line (for example rt.jar)");
        classpath.setPrefRowCount(3);
        transformers.setPromptText("One per line, applied from top to bottom. Indent options under a \"name:\" line.");
        transformers.setPrefRowCount(8);
        log.setEditable(false);
        log.setStyle("-fx-font-family: monospace;");
        sandbox.setSelected(true);
        stop.setDisable(true);

        ComboBox<String> available = new ComboBox<>();
        available.getItems().setAll(findTransformers());
        available.setPromptText("Choose a transformer");
        available.setMaxWidth(Double.MAX_VALUE);
        Button add = new Button("Add");
        add.setOnAction(e -> {
            if (available.getValue() != null) {
                String text = transformers.getText();
                String separator = text.isEmpty() || text.endsWith("\n") ? "" : "\n";
                transformers.appendText(separator + available.getValue() + "\n");
            }
        });
        HBox.setHgrow(available, Priority.ALWAYS);

        Button browseInput = new Button("Browse");
        browseInput.setOnAction(e -> {
            File file = chooser().showOpenDialog(stage);
            if (file != null) {
                input.setText(file.getAbsolutePath());
                if (output.getText().isBlank()) {
                    output.setText(file.getAbsolutePath().replaceFirst("(?i)(\\.jar)?$", "-deobf.jar"));
                }
            }
        });
        Button browseOutput = new Button("Browse");
        browseOutput.setOnAction(e -> {
            File file = chooser().showSaveDialog(stage);
            if (file != null) {
                output.setText(file.getAbsolutePath());
            }
        });
        Button addLibraries = new Button("Add jars");
        addLibraries.setOnAction(e -> {
            List<File> files = chooser().showOpenMultipleDialog(stage);
            if (files != null) {
                files.forEach(file -> {
                    String text = classpath.getText();
                    String separator = text.isEmpty() || text.endsWith("\n") ? "" : "\n";
                    classpath.appendText(separator + file.getAbsolutePath() + "\n");
                });
            }
        });

        detect.setOnAction(e -> execute(true));
        run.setOnAction(e -> execute(false));
        stop.setOnAction(e -> kill());

        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(8);
        ColumnConstraints grow = new ColumnConstraints();
        grow.setHgrow(Priority.ALWAYS);
        form.getColumnConstraints().addAll(new ColumnConstraints(90), grow, new ColumnConstraints(90));
        form.addRow(0, new Label("Input jar"), input, browseInput);
        form.addRow(1, new Label("Output jar"), output, browseOutput);
        form.addRow(2, new Label("Classpath"), classpath, addLibraries);
        form.addRow(3, new Label("Transformers"), new HBox(8, available, add));
        form.add(transformers, 1, 4);

        VBox root = new VBox(8, form, new HBox(16, patchAsm, sandbox),
                new HBox(8, detect, run, stop, status), log);
        root.setPadding(new Insets(12));
        VBox.setVgrow(log, Priority.ALWAYS);

        stage.setTitle("ZByte");
        stage.setScene(new Scene(root, 820, 720));
        stage.show();
    }

    @Override
    public void stop() {
        kill();
    }

    private static FileChooser chooser() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Jar files", "*.jar"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        return chooser;
    }

    private void execute(boolean detectOnly) {
        String in = input.getText().strip();
        String out = output.getText().strip();
        if (!new File(in).isFile()) {
            status.setText("Choose an existing input jar");
            return;
        }
        if (!detectOnly && (out.isEmpty() || new File(out).getAbsoluteFile().equals(new File(in).getAbsoluteFile()))) {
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
            Files.writeString(config, GuiConfig.yaml(in, out,
                    classpath.getText().lines().map(String::strip).filter(line -> !line.isEmpty()).toList(),
                    transformers.getText(), detectOnly, patchAsm.isSelected(), sandbox.isSelected()));

            process = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xss512m",
                    "-cp", System.getProperty("java.class.path"),
                    Main.class.getName(),
                    "--config", config.toString())
                    .redirectErrorStream(true)
                    .start();
        } catch (IOException e) {
            status.setText("Could not start: " + e.getMessage());
            return;
        }

        log.clear();
        setRunning(true);
        status.setText("Running");
        Process current = process;
        Thread reader = new Thread(() -> pump(current), "zbyte-output");
        reader.setDaemon(true);
        reader.start();
    }

    private void pump(Process current) {
        StringBuilder pending = new StringBuilder();
        try (Reader reader = new InputStreamReader(current.getInputStream(), Charset.defaultCharset())) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                synchronized (pending) {
                    boolean idle = pending.isEmpty();
                    pending.append(buffer, 0, read);
                    if (idle) {
                        Platform.runLater(() -> flush(pending));
                    }
                }
            }
        } catch (IOException e) {
            Platform.runLater(() -> log.appendText("Lost process output: " + e.getMessage() + "\n"));
        }
        current.onExit().thenAccept(done -> Platform.runLater(() -> {
            setRunning(false);
            status.setText(done.exitValue() == 0 ? "Finished" : "Failed or stopped (exit code " + done.exitValue() + ")");
        }));
    }

    private void flush(StringBuilder pending) {
        synchronized (pending) {
            log.appendText(pending.toString());
            pending.setLength(0);
        }
        int excess = log.getLength() - MAX_LOG_CHARS;
        if (excess > 0) {
            log.deleteText(0, excess);
            log.end();
        }
    }

    private void setRunning(boolean running) {
        detect.setDisable(running);
        run.setDisable(running);
        stop.setDisable(!running);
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
