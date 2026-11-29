package dev.joyel.zbyte.executor.insn.handlers;

import static org.objectweb.asm.Opcodes.*;

import dev.joyel.zbyte.executor.Context;
import dev.joyel.zbyte.executor.MethodExecutor;
import dev.joyel.zbyte.executor.defined.types.JavaClass;
import dev.joyel.zbyte.executor.defined.types.JavaFieldHandle;
import dev.joyel.zbyte.executor.defined.types.JavaHandle;
import dev.joyel.zbyte.executor.defined.types.JavaMethodHandle;
import dev.joyel.zbyte.executor.exceptions.ExecutionException;
import dev.joyel.zbyte.executor.exceptions.NoSuchMethodHandlerException;
import dev.joyel.zbyte.executor.insn.ExecutionFrame;
import dev.joyel.zbyte.executor.insn.InsnDispatcher;
import dev.joyel.zbyte.executor.values.JavaByte;
import dev.joyel.zbyte.executor.values.JavaDouble;
import dev.joyel.zbyte.executor.values.JavaFloat;
import dev.joyel.zbyte.executor.values.JavaInteger;
import dev.joyel.zbyte.executor.values.JavaLong;
import dev.joyel.zbyte.executor.values.JavaObject;
import dev.joyel.zbyte.executor.values.JavaShort;
import dev.joyel.zbyte.executor.values.JavaTop;
import dev.joyel.zbyte.executor.values.JavaValue;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;

import java.util.ArrayList;
import java.util.List;

public final class ConstantHandlers {
    private ConstantHandlers() {
    }

    public static void register(InsnDispatcher dispatcher) {
        dispatcher.set((f, i) -> {
        }, NOP);
        dispatcher.set((f, i) -> f.stack.add(0, new JavaObject(null, "java/lang/Object")), ACONST_NULL);
        dispatcher.set((f, i) -> f.stack.add(0, new JavaInteger(i.getOpcode() - 3)),
                ICONST_M1, ICONST_0, ICONST_1, ICONST_2, ICONST_3, ICONST_4, ICONST_5);
        dispatcher.set((f, i) -> {
            f.stack.add(0, new JavaLong(i.getOpcode() - 9));
            f.stack.add(0, new JavaTop());
        }, LCONST_0, LCONST_1);
        dispatcher.set((f, i) -> f.stack.add(0, new JavaFloat(i.getOpcode() - 11)), FCONST_0, FCONST_1, FCONST_2);
        dispatcher.set((f, i) -> {
            f.stack.add(0, new JavaDouble(i.getOpcode() - 14));
            f.stack.add(0, new JavaTop());
        }, DCONST_0, DCONST_1);
        dispatcher.set((f, i) -> f.stack.add(0, new JavaByte((byte) ((IntInsnNode) i).operand)), BIPUSH);
        dispatcher.set((f, i) -> f.stack.add(0, new JavaShort((short) ((IntInsnNode) i).operand)), SIPUSH);
        dispatcher.set(ConstantHandlers::ldc, LDC);
    }

    private static void ldc(ExecutionFrame f, AbstractInsnNode insn) {
        Object load = ((LdcInsnNode) insn).cst;
        if (load instanceof Type) {
            f.stack.add(0, constantTypeValue(f.context, (Type) load));
        } else if (load instanceof Handle) {
            f.stack.add(0, JavaValue.valueOf(toJavaHandle((Handle) load)));
        } else if (load instanceof ConstantDynamic) {
            JavaValue resolved = resolveConstantDynamicValue(f.context, (ConstantDynamic) load);
            f.stack.add(0, resolved);
            if (resolved instanceof JavaLong || resolved instanceof JavaDouble) {
                f.stack.add(0, new JavaTop());
            }
        } else if (load instanceof Integer) {
            f.stack.add(0, new JavaInteger((Integer) load));
        } else if (load instanceof Float) {
            f.stack.add(0, new JavaFloat((Float) load));
        } else if (load instanceof Double) {
            f.stack.add(0, new JavaDouble((Double) load));
            f.stack.add(0, new JavaTop());
        } else if (load instanceof Long) {
            f.stack.add(0, new JavaLong((Long) load));
            f.stack.add(0, new JavaTop());
        } else if (load instanceof String) {
            f.stack.add(0, new JavaObject(load, "java/lang/String"));
        } else {
            throw new ExecutionException("Unexpected ldc type " + (load == null ? "null" : load.getClass()));
        }
    }

    static JavaValue constantTypeValue(Context context, Type type) {
        if (type.getSort() == Type.METHOD) {
            return new JavaObject(type.getDescriptor(), "java/lang/invoke/MethodType");
        }
        String name = (type.getSort() != Type.OBJECT && type.getSort() != Type.ARRAY)
                ? type.getClassName()
                : type.getInternalName().replace('/', '.');
        return JavaValue.valueOf(new JavaClass(name, context));
    }

    static JavaHandle toJavaHandle(Handle handle) {
        switch (handle.getTag()) {
            case H_GETFIELD:
                return new JavaFieldHandle(handle.getOwner(), handle.getName(), handle.getDesc(), "virtual", false);
            case H_GETSTATIC:
                return new JavaFieldHandle(handle.getOwner(), handle.getName(), handle.getDesc(), "static", false);
            case H_PUTFIELD:
                return new JavaFieldHandle(handle.getOwner(), handle.getName(), handle.getDesc(), "virtual", true);
            case H_PUTSTATIC:
                return new JavaFieldHandle(handle.getOwner(), handle.getName(), handle.getDesc(), "static", true);
            case H_INVOKESTATIC:
                return new JavaMethodHandle(handle.getOwner(), handle.getName(), handle.getDesc(), "static");
            case H_INVOKEVIRTUAL:
            case H_INVOKEINTERFACE:
                return new JavaMethodHandle(handle.getOwner(), handle.getName(), handle.getDesc(), "virtual");
            case H_INVOKESPECIAL:
            case H_NEWINVOKESPECIAL:
                return new JavaMethodHandle(handle.getOwner(), handle.getName(), handle.getDesc(), "special");
            default:
                throw new ExecutionException("Unsupported MethodHandle tag " + handle.getTag());
        }
    }

    static JavaValue resolveConstantDynamicValue(Context context, ConstantDynamic condy) {
        if (context.constantDynamics.containsKey(condy)) {
            return context.constantDynamics.get(condy).copy();
        }
        Handle bsm = condy.getBootstrapMethod();
        if (bsm.getTag() != H_INVOKESTATIC) {
            throw new ExecutionException("Unsupported ConstantDynamic bootstrap tag " + bsm.getTag());
        }
        List<JavaValue> args = new ArrayList<>();
        args.add(new JavaObject(null, "java/lang/invoke/MethodHandles$Lookup"));
        args.add(JavaValue.valueOf(condy.getName()));
        Type condyType = Type.getType(condy.getDescriptor());
        args.add(constantTypeValue(context, condyType));
        Type[] paramTypes = Type.getArgumentTypes(bsm.getDesc());
        for (int i = 0; i < condy.getBootstrapMethodArgumentCount(); i++) {
            Type declared = i + 3 < paramTypes.length
                    ? paramTypes[i + 3]
                    : (paramTypes.length > 0 ? paramTypes[paramTypes.length - 1] : Type.getType(Object.class));
            args.add(InvokeHandlers.bootstrapArgument(context, condy.getBootstrapMethodArgument(i), declared));
        }
        if (!context.provider.canInvokeMethod(bsm.getOwner(), bsm.getName(), bsm.getDesc(), null, args, context)) {
            throw new NoSuchMethodHandlerException("Could not find ConstantDynamic bootstrap "
                    + bsm.getOwner() + " " + bsm.getName() + bsm.getDesc());
        }
        Object resolved = context.provider.invokeMethod(bsm.getOwner(), bsm.getName(), bsm.getDesc(), null, args, context);
        resolved = MethodExecutor.convert(resolved, condyType.getDescriptor());
        if (condyType.getSort() == Type.FLOAT && resolved instanceof Number) {
            resolved = ((Number) resolved).floatValue();
        } else if (condyType.getSort() == Type.DOUBLE && resolved instanceof Number) {
            resolved = ((Number) resolved).doubleValue();
        }
        List<JavaValue> tmp = new ArrayList<>();
        InvokeHandlers.pushReturned(tmp, condyType, resolved);
        JavaValue cached;
        if (tmp.isEmpty()) {
            cached = JavaValue.valueOf(null);
        } else {
            if (tmp.get(0) instanceof JavaTop) {
                tmp.remove(0);
            }
            cached = tmp.remove(0);
        }
        context.constantDynamics.put(condy, cached);
        return cached.copy();
    }
}
