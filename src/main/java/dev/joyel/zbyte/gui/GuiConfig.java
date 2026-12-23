package dev.joyel.zbyte.gui;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class GuiConfig {
    record Form(String input, String output, List<String> path, String transformers, boolean patchAsm, boolean sandbox) {
    }

    private GuiConfig() {
    }

    static Map<String, Object> read(String yaml) {
        return map(new Yaml().load(yaml), "The config");
    }

    static Form form(Map<String, Object> config) {
        StringBuilder transformers = new StringBuilder();
        for (Object item : list(config.get("transformers"), "transformers")) {
            if (item instanceof String name) {
                transformers.append(name).append('\n');
            } else {
                Map<String, Object> options = map(item, "Each transformer");
                transformers.append(dump(options, options.size() > 1
                        ? DumperOptions.FlowStyle.FLOW : DumperOptions.FlowStyle.AUTO));
            }
        }
        Object sandbox = config.get("sandbox");
        return new Form(
                text(config.get("input")),
                text(config.get("output")),
                list(config.get("path"), "path").stream().map(String::valueOf).toList(),
                transformers.toString(),
                Boolean.TRUE.equals(config.get("patchAsm")),
                sandbox == null || !Boolean.FALSE.equals(map(sandbox, "sandbox").get("enabled")));
    }

    static String merge(Map<String, Object> loaded, String formYaml) {
        Map<String, Object> result = new LinkedHashMap<>(loaded);
        Map<String, Object> form = read(formYaml);
        List.of("input", "output", "path", "detect", "patchAsm").forEach(result::remove);
        if (!Boolean.TRUE.equals(form.get("detect"))) {
            result.remove("transformers");
        }
        Object previous = result.get("sandbox");
        Map<String, Object> sandbox = new LinkedHashMap<>(previous == null ? Map.of() : map(previous, "sandbox"));
        sandbox.putAll(map(form.remove("sandbox"), "sandbox"));
        result.putAll(form);
        result.put("sandbox", sandbox);
        result.values().removeIf(value -> value == null || "".equals(value));
        return dump(result, DumperOptions.FlowStyle.AUTO);
    }

    private static String dump(Object value, DumperOptions.FlowStyle style) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(style == DumperOptions.FlowStyle.AUTO ? DumperOptions.FlowStyle.BLOCK : style);
        options.setWidth(Integer.MAX_VALUE);
        return new Yaml(options).dump(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value, String name) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new IllegalArgumentException(name + " must be a set of \"key: value\" lines");
    }

    private static List<?> list(Object value, String name) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            return list;
        }
        throw new IllegalArgumentException(name + " must be a list");
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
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
