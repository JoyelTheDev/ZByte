package dev.joyel.zbyte.trace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;

public final class Trace {
    private static final int MAX_ENTRIES = 50_000;
    private static final Set<String> SEEN = new HashSet<>();
    private static volatile Path log;

    private Trace() {
    }

    static void open(Path file) {
        log = file;
    }

    public static synchronized void record(String value, String source) {
        if (log == null || value == null || SEEN.size() >= MAX_ENTRIES) {
            return;
        }
        String line = source + "\t" + value.replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n");
        if (SEEN.add(line)) {
            try {
                Files.writeString(log, line + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                System.err.println("Trace log failed: " + e.getMessage());
                log = null;
            }
        }
    }
}
