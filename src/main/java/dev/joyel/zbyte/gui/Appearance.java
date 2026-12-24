package dev.joyel.zbyte.gui;

import com.formdev.flatlaf.FlatDarculaLaf;
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatIntelliJLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.prefs.Preferences;

final class Appearance extends JPanel {
    private static final Preferences PREFERENCES = Preferences.userNodeForPackage(Appearance.class);
    private static final Map<String, Supplier<FlatLaf>> THEMES = new LinkedHashMap<>();
    private static final int WALLPAPER_DIM = 170;

    static {
        THEMES.put("Dark", FlatDarkLaf::new);
        THEMES.put("Darcula", FlatDarculaLaf::new);
        THEMES.put("Light", FlatLightLaf::new);
        THEMES.put("IntelliJ", FlatIntelliJLaf::new);
    }

    private BufferedImage wallpaper;

    Appearance() {
        super(new BorderLayout(0, 8));
        wallpaper = read(PREFERENCES.get("wallpaper", ""));
    }

    static void applyTheme() {
        String accent = PREFERENCES.get("accent", "");
        FlatLaf.setGlobalExtraDefaults(accent.isEmpty() ? Map.of() : Map.of("@accentColor", accent));
        FlatLaf.setup(THEMES.getOrDefault(PREFERENCES.get("theme", "Dark"), FlatDarkLaf::new).get());
    }

    JMenu menu() {
        JMenu themes = new JMenu("Theme");
        ButtonGroup group = new ButtonGroup();
        String current = PREFERENCES.get("theme", "Dark");
        for (String name : THEMES.keySet()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(name, name.equals(current));
            item.addActionListener(e -> {
                PREFERENCES.put("theme", name);
                restyle();
            });
            group.add(item);
            themes.add(item);
        }
        JMenuItem accent = new JMenuItem("Accent colour...");
        accent.addActionListener(e -> {
            Color color = JColorChooser.showDialog(this, "Accent colour", UIManager.getColor("Component.accentColor"));
            if (color != null) {
                PREFERENCES.put("accent", String.format("#%06x", color.getRGB() & 0xffffff));
                restyle();
            }
        });
        JMenuItem choose = new JMenuItem("Wallpaper...");
        choose.addActionListener(e -> chooseWallpaper());
        JMenuItem reset = new JMenuItem("Reset look");
        reset.addActionListener(e -> {
            PREFERENCES.remove("accent");
            PREFERENCES.remove("wallpaper");
            PREFERENCES.remove("theme");
            wallpaper = null;
            themes.getItem(0).setSelected(true);
            restyle();
        });

        JMenu settings = new JMenu("Settings");
        settings.add(themes);
        settings.add(accent);
        settings.add(choose);
        settings.addSeparator();
        settings.add(reset);
        return settings;
    }

    void refresh() {
        setTransparent(this, wallpaper != null);
        revalidate();
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (wallpaper == null) {
            return;
        }
        Graphics2D canvas = (Graphics2D) graphics.create();
        canvas.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        double scale = Math.max((double) getWidth() / wallpaper.getWidth(), (double) getHeight() / wallpaper.getHeight());
        int width = (int) Math.ceil(wallpaper.getWidth() * scale);
        int height = (int) Math.ceil(wallpaper.getHeight() * scale);
        canvas.drawImage(wallpaper, (getWidth() - width) / 2, (getHeight() - height) / 2, width, height, null);
        Color base = getBackground();
        canvas.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), WALLPAPER_DIM));
        canvas.fillRect(0, 0, getWidth(), getHeight());
        canvas.dispose();
    }

    private void restyle() {
        applyTheme();
        FlatLaf.updateUI();
        refresh();
    }

    private void chooseWallpaper() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Images", "png", "jpg", "jpeg", "gif", "bmp"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        String path = chooser.getSelectedFile().getAbsolutePath();
        BufferedImage image = read(path);
        if (image == null) {
            JOptionPane.showMessageDialog(this, "That file could not be read as an image");
            return;
        }
        wallpaper = image;
        PREFERENCES.put("wallpaper", path);
        refresh();
    }

    private static BufferedImage read(String path) {
        if (path.isEmpty()) {
            return null;
        }
        try {
            return ImageIO.read(new File(path));
        } catch (IOException e) {
            return null;
        }
    }

    private static void setTransparent(Container parent, boolean transparent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JPanel || child instanceof JScrollPane || child instanceof JViewport
                    || child instanceof JTextArea || child instanceof JCheckBox || child instanceof JSplitPane) {
                ((JComponent) child).setOpaque(!transparent);
            }
            if (child instanceof Container container) {
                setTransparent(container, transparent);
            }
        }
    }
}
