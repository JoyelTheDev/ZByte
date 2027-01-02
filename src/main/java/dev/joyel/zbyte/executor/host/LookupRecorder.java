package dev.joyel.zbyte.executor.host;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;
import java.util.List;

import dev.joyel.zbyte.executor.sandbox.SandboxViolationException;
import org.objectweb.asm.Opcodes;

public final class LookupRecorder {

    public static final List<Class<?>> RESOLVER = List.of(MutableCallSite.class, Lookup.class, MethodType.class, String.class, int.class, Object[].class);

    public static final class Resolved extends Error {
        public final int opcode;
        public final Class<?> owner;
        public final String name;
        public final MethodType type;

        public Resolved(int opcode, Class<?> owner, String name, MethodType type) {
            super(null, null, false, false);
            this.opcode = opcode;
            this.owner = owner;
            this.name = name;
            this.type = type;
        }
    }

    public static volatile boolean armed;

    private LookupRecorder() {
    }

    private static void record(int opcode, Class<?> owner, String name, MethodType type) {
        long depth = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames -> frames
                .filter(f -> f.getDeclaringClass().getClassLoader() instanceof HostClassLoader)
                .filter(f -> f.getMethodType().parameterList().equals(RESOLVER))
                .count());
        if (armed && depth == 1) {
            throw new Resolved(opcode, owner, name, type);
        }
    }

    public static MethodHandle findStatic(Lookup l, Class<?> c, String n, MethodType t) throws ReflectiveOperationException {
        record(Opcodes.INVOKESTATIC, c, n, t);
        return l.findStatic(c, n, t);
    }

    public static MethodHandle findVirtual(Lookup l, Class<?> c, String n, MethodType t) throws ReflectiveOperationException {
        record(c.isInterface() ? Opcodes.INVOKEINTERFACE : Opcodes.INVOKEVIRTUAL, c, n, t);
        return l.findVirtual(c, n, t);
    }

    public static MethodHandle findSpecial(Lookup l, Class<?> c, String n, MethodType t, Class<?> caller) throws ReflectiveOperationException {
        record(Opcodes.INVOKESPECIAL, c, n, t);
        return l.findSpecial(c, n, t, caller);
    }

    public static MethodHandle findGetter(Lookup l, Class<?> c, String n, Class<?> t) throws ReflectiveOperationException {
        record(Opcodes.GETFIELD, c, n, MethodType.methodType(t));
        return l.findGetter(c, n, t);
    }

    public static MethodHandle findSetter(Lookup l, Class<?> c, String n, Class<?> t) throws ReflectiveOperationException {
        record(Opcodes.PUTFIELD, c, n, MethodType.methodType(void.class, t));
        return l.findSetter(c, n, t);
    }

    public static MethodHandle findStaticGetter(Lookup l, Class<?> c, String n, Class<?> t) throws ReflectiveOperationException {
        record(Opcodes.GETSTATIC, c, n, MethodType.methodType(t));
        return l.findStaticGetter(c, n, t);
    }

    public static MethodHandle findStaticSetter(Lookup l, Class<?> c, String n, Class<?> t) throws ReflectiveOperationException {
        record(Opcodes.PUTSTATIC, c, n, MethodType.methodType(void.class, t));
        return l.findStaticSetter(c, n, t);
    }

    public static void deny(String call) {
        throw new SandboxViolationException("Blocked " + call);
    }
}
