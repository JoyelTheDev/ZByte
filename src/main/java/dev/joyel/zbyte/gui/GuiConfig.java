package dev.joyel.zbyte.gui;

import java.util.List;

final class GuiConfig {
    private GuiConfig() {
    }

    static String yaml(String input, String output, List<String> path, String transformers,
                       boolean detect, boolean patchAsm, boolean sandbox) {
        StringBuilder yaml = new StringBuilder("input: ").append(quote(input)).append('\n');
        if (detect) {
            yaml.append("detect: true\n");
        } else {
            yaml.append("output: ").append(quote(output)).append('\n');
        }
        if (!path.isEmpty()) {
            yaml.append("path:\n");
            path.forEach(entry -> yaml.append("  - ").append(quote(entry)).append('\n'));
        }
        yaml.append("patchAsm: ").append(patchAsm).append('\n');
        yaml.append("sandbox:\n  enabled: ").append(sandbox).append('\n');
        if (!detect) {
            yaml.append("transformers:\n");
            transformers.lines()
                    .filter(line -> !line.isBlank())
                    .forEach(line -> yaml.append(Character.isWhitespace(line.charAt(0)) ? "    " : "  - ")
                            .append(line).append('\n'));
        }
        return yaml.toString();
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "''") + "'";
    }
}
