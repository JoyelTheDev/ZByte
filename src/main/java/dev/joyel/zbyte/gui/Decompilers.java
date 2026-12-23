package dev.joyel.zbyte.gui;

import org.benf.cfr.reader.api.CfrDriver;
import org.benf.cfr.reader.api.ClassFileSource;
import org.benf.cfr.reader.api.OutputSinkFactory;
import org.benf.cfr.reader.bytecode.analysis.parse.utils.Pair;
import org.jetbrains.java.decompiler.api.Decompiler;
import org.jetbrains.java.decompiler.main.extern.IFernflowerLogger;
import org.jetbrains.java.decompiler.main.extern.IResultSaver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class Decompilers {
    private Decompilers() {
    }

    static String cfr(Path jar, String name) throws IOException {
        StringBuilder result = new StringBuilder();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ClassFileSource source = new ClassFileSource() {
                @Override
                public void informAnalysisRelativePathDetail(String usePath, String classFilePath) {
                }

                @Override
                public Collection<String> addJar(String path) {
                    return List.of();
                }

                @Override
                public String getPossiblyRenamedPath(String path) {
                    return path;
                }

                @Override
                public Pair<byte[], String> getClassFileContent(String path) throws IOException {
                    ZipEntry entry = zip.getEntry(path);
                    if (entry == null) {
                        throw new IOException("Not in jar: " + path);
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        return Pair.make(in.readAllBytes(), path);
                    }
                }
            };
            OutputSinkFactory sinks = new OutputSinkFactory() {
                @Override
                public List<SinkClass> getSupportedSinks(SinkType type, Collection<SinkClass> available) {
                    return List.of(SinkClass.STRING);
                }

                @Override
                public <T> Sink<T> getSink(SinkType type, SinkClass sinkClass) {
                    return value -> {
                        if (type == SinkType.JAVA) {
                            result.append(value);
                        }
                    };
                }
            };
            new CfrDriver.Builder().withClassFileSource(source).withOutputSink(sinks).build()
                    .analyse(List.of(name + ".class"));
        }
        return result.toString();
    }

    static String vineflower(Path jar, String name) throws IOException {
        Path directory = Files.createTempDirectory("zbyte-decompile");
        StringBuilder result = new StringBuilder();
        try {
            List<java.io.File> files = new ArrayList<>();
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                for (ZipEntry entry : zip.stream().toList()) {
                    String path = entry.getName();
                    if (path.equals(name + ".class") || path.startsWith(name + "$") && path.endsWith(".class")) {
                        Path file = directory.resolve(path).normalize();
                        if (file.startsWith(directory)) {
                            Files.createDirectories(file.getParent());
                            try (InputStream in = zip.getInputStream(entry)) {
                                Files.copy(in, file);
                            }
                            files.add(file.toFile());
                        }
                    }
                }
            }
            IResultSaver saver = new IResultSaver() {
                @Override
                public void saveFolder(String path) {
                }

                @Override
                public void copyFile(String source, String path, String entryName) {
                }

                @Override
                public void saveClassFile(String path, String qualifiedName, String entryName, String content, int[] mapping) {
                    result.append(content);
                }

                @Override
                public void createArchive(String path, String archiveName, Manifest manifest) {
                }

                @Override
                public void saveDirEntry(String path, String archiveName, String entryName) {
                }

                @Override
                public void copyEntry(String source, String path, String archiveName, String entry) {
                }

                @Override
                public void saveClassEntry(String path, String archiveName, String qualifiedName, String entryName, String content) {
                    result.append(content);
                }

                @Override
                public void closeArchive(String path, String archiveName) {
                }
            };
            IFernflowerLogger quiet = new IFernflowerLogger() {
                @Override
                public void writeMessage(String message, Severity severity) {
                }

                @Override
                public void writeMessage(String message, Severity severity, Throwable error) {
                }
            };
            Decompiler.builder().inputs(files.toArray(java.io.File[]::new)).output(saver).logger(quiet)
                    .build().decompile();
        } finally {
            try (Stream<Path> paths = Files.walk(directory)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
        return result.toString();
    }
}
