package dev.joyel.zbyte.gui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.zip.ZipFile;

final class DecompilerWindow extends JFrame {
    private final JComboBox<String> engine = new JComboBox<>(new String[]{"Vineflower", "CFR"});

    DecompilerWindow(Path before, Path after) {
        super("ZByte decompiler");
        Pane left = new Pane("Input", before);
        Pane right = new Pane("Output", after);
        left.classes.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && left.classes.getSelectedValue() != null) {
                right.classes.setSelectedValue(left.classes.getSelectedValue(), true);
            }
        });
        engine.addActionListener(e -> {
            left.render();
            right.render();
        });
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.5);
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("Decompiler"));
        top.add(engine);
        add(top, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        setSize(1200, 760);
        setLocationByPlatform(true);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
    }

    private final class Pane extends JPanel {
        private final JList<String> classes = new JList<>();
        private final JTextArea code = new JTextArea();
        private final Path jar;
        private int request;

        private Pane(String title, Path jar) {
            super(new BorderLayout(4, 4));
            this.jar = jar;
            code.setEditable(false);
            code.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            classes.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            JTextField filter = new JTextField();
            List<String> names = names();
            classes.setListData(names.toArray(String[]::new));
            filter.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    apply();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    apply();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    apply();
                }

                private void apply() {
                    String text = filter.getText().toLowerCase();
                    classes.setListData(names.stream().filter(n -> n.toLowerCase().contains(text)).toArray(String[]::new));
                }
            });
            classes.addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    render();
                }
            });
            JPanel top = new JPanel(new BorderLayout(4, 4));
            top.add(new JLabel(title + (jar == null ? ": no jar yet" : ": " + jar.getFileName())), BorderLayout.NORTH);
            top.add(filter, BorderLayout.SOUTH);
            JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(classes), new JScrollPane(code));
            split.setDividerLocation(200);
            add(top, BorderLayout.NORTH);
            add(split, BorderLayout.CENTER);
        }

        private List<String> names() {
            if (jar == null || !Files.isRegularFile(jar)) {
                return List.of();
            }
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                return zip.stream().map(entry -> entry.getName())
                        .filter(name -> name.endsWith(".class") && !name.contains("$"))
                        .map(name -> name.substring(0, name.length() - 6))
                        .sorted()
                        .toList();
            } catch (IOException e) {
                code.setText("Could not open the jar: " + e.getMessage());
                return List.of();
            }
        }

        private void render() {
            String name = classes.getSelectedValue();
            if (name == null) {
                return;
            }
            int current = ++request;
            boolean cfr = "CFR".equals(engine.getSelectedItem());
            code.setText("Decompiling...");
            new SwingWorker<String, Void>() {
                @Override
                protected String doInBackground() throws Exception {
                    return cfr ? Decompilers.cfr(jar, name) : Decompilers.vineflower(jar, name);
                }

                @Override
                protected void done() {
                    if (current != request) {
                        return;
                    }
                    try {
                        code.setText(get());
                    } catch (InterruptedException | ExecutionException e) {
                        code.setText("Decompile failed: " + e.getCause());
                    }
                    code.setCaretPosition(0);
                }
            }.execute();
        }
    }
}
