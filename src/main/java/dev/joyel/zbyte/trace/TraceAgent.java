package dev.joyel.zbyte.trace;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.List;

public final class TraceAgent implements ClassFileTransformer {
    private static final String TRACE = Type.getInternalName(Trace.class);
    private final Path classes;
    private final String self = location(TraceAgent.class.getProtectionDomain());

    private TraceAgent(Path classes) {
        this.classes = classes;
    }

    public static void premain(String directory, Instrumentation instrumentation) throws IOException {
        Path output = Path.of(directory).toAbsolutePath().normalize();
        Path classes = Files.createDirectories(output.resolve("classes"));
        Trace.open(output.resolve("trace.txt"));
        Trace.record("started", "agent");
        instrumentation.addTransformer(new TraceAgent(classes));
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
                            ProtectionDomain domain, byte[] bytes) {
        try {
            if (loader == null || loader == ClassLoader.getPlatformClassLoader()
                    || self != null && self.equals(location(domain))) {
                return null;
            }
            String className = name != null ? name : new ClassReader(bytes).getClassName();
            if (List.of("java/", "jdk/", "sun/", "com/sun/proxy/").stream().anyMatch(className::startsWith)) {
                return null;
            }
            dump(className, bytes);
            Trace.record(className, "class");
            return seesTrace(loader) ? instrument(bytes) : null;
        } catch (Throwable t) {
            System.err.println("Trace skipped " + name + ": " + t);
            return null;
        }
    }

    private void dump(String className, byte[] bytes) throws IOException {
        Path file = classes.resolve(className + ".class").normalize();
        if (file.startsWith(classes)) {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        }
    }

    private static String location(ProtectionDomain domain) {
        return domain == null || domain.getCodeSource() == null || domain.getCodeSource().getLocation() == null
                ? null : domain.getCodeSource().getLocation().toString();
    }

    private static boolean seesTrace(ClassLoader loader) {
        for (ClassLoader current = loader; current != null; current = current.getParent()) {
            if (current == Trace.class.getClassLoader()) {
                return true;
            }
        }
        return false;
    }

    static byte[] instrument(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                String source = reader.getClassName() + "." + name + desc;
                boolean decryptor = (access & Opcodes.ACC_STATIC) != 0
                        && desc.endsWith(")Ljava/lang/String;") && !desc.startsWith("()");
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, desc, signature, exceptions)) {
                    @Override
                    public void visitInsn(int opcode) {
                        if (decryptor && opcode == Opcodes.ARETURN) {
                            record("string " + source);
                        }
                        super.visitInsn(opcode);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String method, String type, boolean isInterface) {
                        if (owner.equals("java/lang/Class")) {
                            if (method.equals("forName") && type.startsWith("(Ljava/lang/String;)")
                                    || method.endsWith("Field") && type.startsWith("(Ljava/lang/String;)")) {
                                record(method + " in " + source);
                            } else if (method.endsWith("Method") && type.startsWith("(Ljava/lang/String;[Ljava/lang/Class;)")) {
                                super.visitInsn(Opcodes.SWAP);
                                record(method + " in " + source);
                                super.visitInsn(Opcodes.SWAP);
                            }
                        }
                        super.visitMethodInsn(opcode, owner, method, type, isInterface);
                    }

                    private void record(String label) {
                        super.visitInsn(Opcodes.DUP);
                        super.visitLdcInsn(label);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, TRACE, "record",
                                "(Ljava/lang/String;Ljava/lang/String;)V", false);
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }
}
