package dev.joyel.zbyte.trace;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class Recovery {
    private Recovery() {
    }

    public static int merge(Path input, Path dumped, Path output) throws IOException {
        Map<String, byte[]> changed = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(input.toFile()); Stream<Path> files = Files.walk(dumped)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = dumped.relativize(file).toString().replace('\\', '/');
                byte[] bytes = Files.readAllBytes(file);
                ZipEntry original = zip.getEntry(name);
                if (original == null || !Arrays.equals(bytes, read(zip, original))) {
                    changed.put(name, bytes);
                }
            }
            Set<String> written = new HashSet<>(changed.keySet());
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(output))) {
                for (ZipEntry entry : zip.stream().toList()) {
                    if (written.add(entry.getName())) {
                        write(out, entry.getName(), read(zip, entry));
                    }
                }
                for (Map.Entry<String, byte[]> entry : changed.entrySet()) {
                    write(out, entry.getKey(), entry.getValue());
                }
            }
        }
        return changed.size();
    }

    private static byte[] read(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static void write(OutputStream out, String name, byte[] bytes) throws IOException {
        ZipOutputStream zip = (ZipOutputStream) out;
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}
