package dev.joyel.zbyte.executor.host;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;

import dev.joyel.zbyte.executor.sandbox.SandboxPolicy;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.ClassNode;

public final class HostClassLoader extends ClassLoader {

    private static final String LOOKUP = "java/lang/invoke/MethodHandles$Lookup";

    private final Map<String, ClassNode> classes;
    private final Map<ClassNode, ClassReader> readers;

    public HostClassLoader(Map<String, ClassNode> classes, Map<ClassNode, ClassReader> readers) {
        super(ClassLoader.getPlatformClassLoader());
        this.classes = classes;
        this.readers = readers;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        return name.equals(LookupRecorder.class.getName()) ? LookupRecorder.class : super.loadClass(name, resolve);
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        ClassNode node = classes.get(name.replace('.', '/'));
        if (node == null || !readers.containsKey(node)) {
            throw new ClassNotFoundException(name);
        }
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        readers.get(node).accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String method, String desc, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, method, desc, signature, exceptions)) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String call, String callDesc, boolean itf) {
                        SandboxPolicy policy = SandboxPolicy.active();
                        if (policy.isDenied(owner, call)) {
                            policy.record("host call", owner, call);
                            if (policy.blocks(owner, call)) {
                                super.visitLdcInsn(owner + "." + call);
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, Type.getInternalName(LookupRecorder.class), "deny",
                                        "(Ljava/lang/String;)V", false);
                            }
                        }
                        if (owner.equals(LOOKUP) && call.matches("find(Static|Virtual|Special|Getter|Setter|StaticGetter|StaticSetter)")) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, Type.getInternalName(LookupRecorder.class), call,
                                    "(L" + LOOKUP + ";" + callDesc.substring(1), false);
                        } else {
                            super.visitMethodInsn(opcode, owner, call, callDesc, itf);
                        }
                    }
                };
            }
        }, 0);
        byte[] bytes = writer.toByteArray();
        return defineClass(name, bytes, 0, bytes.length);
    }

    public Class<?> type(Type type) throws ClassNotFoundException {
        return Class.forName(type.getSort() == Type.ARRAY ? type.getDescriptor().replace('/', '.') : type.getClassName(), false, this);
    }

    public Object bootstrap(ClassNode caller, Handle bsm, String name, Object type, Object[] args) throws Throwable {
        Class<?> owner = type(Type.getObjectType(bsm.getOwner()));
        Method method = Arrays.stream(owner.getDeclaredMethods())
                .filter(m -> m.getName().equals(bsm.getName()) && Type.getMethodDescriptor(m).equals(bsm.getDesc()))
                .findFirst()
                .orElseThrow(NoSuchMethodException::new);
        method.setAccessible(true);
        Object[] all = new Object[args.length + 3];
        all[0] = MethodHandles.privateLookupIn(type(Type.getObjectType(caller.name)), MethodHandles.lookup());
        all[1] = name;
        all[2] = type;
        System.arraycopy(args, 0, all, 3, args.length);
        return method.invoke(null, all);
    }
}
