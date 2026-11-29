package dev.joyel.zbyte.executor.insn.handlers;

import static org.objectweb.asm.Opcodes.*;

import dev.joyel.zbyte.executor.Context;
import dev.joyel.zbyte.executor.MethodExecutor;
import dev.joyel.zbyte.executor.insn.ExecutionFrame;
import dev.joyel.zbyte.executor.insn.InsnDispatcher;
import dev.joyel.zbyte.executor.values.JavaArray;
import dev.joyel.zbyte.executor.values.JavaObject;
import dev.joyel.zbyte.executor.values.JavaValue;
import dev.joyel.zbyte.utils.TypeStore;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;

import java.util.AbstractMap;
import java.util.Map.Entry;
import java.util.Objects;

public final class FieldHandlers {
    private FieldHandlers() {
    }

    public static void register(InsnDispatcher dispatcher) {
        dispatcher.set((f, i) -> read(f, (FieldInsnNode) i, null), GETSTATIC);
        dispatcher.set((f, i) -> {
            JavaValue instance = f.stack.remove(0);
            read(f, (FieldInsnNode) i, instance);
        }, GETFIELD);
        dispatcher.set((f, i) -> {
            JavaValue value = StackOps.popWide(f.stack);
            write(f, (FieldInsnNode) i, null, value);
        }, PUTSTATIC);
        dispatcher.set((f, i) -> {
            JavaValue value = StackOps.popWide(f.stack);
            JavaValue instance = f.stack.remove(0);
            write(f, (FieldInsnNode) i, instance, value);
        }, PUTFIELD);
    }

    @SuppressWarnings("unchecked")
    private static void read(ExecutionFrame f, FieldInsnNode cast, JavaValue instance) {
        Context context = f.context;
        Type type = Type.getType(cast.desc);
        Object provided = context.provider.getField(cast.owner, cast.name, cast.desc, instance, context);
        if (provided == null && type.getSort() != Type.OBJECT && type.getSort() != Type.ARRAY) {
            Object rawValue = null;
            if (instance == null && context.dictionary != null) {
                ClassNode fieldClass = context.dictionary.get(cast.owner);
                if (fieldClass == null) {
                    for (ClassNode cn : context.dictionary.values()) {
                        if (cn.name.equals(cast.owner)) {
                            fieldClass = cn;
                            break;
                        }
                    }
                }
                if (fieldClass != null) {
                    rawValue = fieldClass.fields.stream()
                            .filter(field -> field.name.equals(cast.name) && field.desc.equals(cast.desc))
                            .map(field -> field.value)
                            .filter(Objects::nonNull)
                            .findFirst().orElse(null);
                }
            }
            provided = defaultOrConvertPrimitive(type.getSort(), rawValue);
            context.provider.setField(cast.owner, cast.name, cast.desc, instance, provided, context);
        }
        StackOps.push(f.stack, type.getSort(), provided, (stack, value) -> {
            Entry<Object, String> stored = TypeStore.getFieldFromStore(cast.owner, cast.name, cast.desc, instance);
            if (value != null && value.getClass().isArray()) {
                if (stored != null) {
                    Entry<Object, String[]> entry = (Entry<Object, String[]>) stored.getKey();
                    stack.add(0, new JavaArray(entry.getKey(), entry.getValue()));
                } else {
                    stack.add(0, new JavaArray(value));
                }
            } else if (stored == null) {
                stack.add(0, JavaValue.valueOf(value));
            } else {
                stack.add(0, new JavaObject(value, stored.getValue()));
            }
        });
    }

    private static void write(ExecutionFrame f, FieldInsnNode cast, JavaValue instance, JavaValue value) {
        if (value instanceof JavaArray) {
            TypeStore.setFieldToStore(cast.owner, cast.name, cast.desc, instance,
                    new AbstractMap.SimpleEntry<>(((JavaArray) value).getObjectArrayWithValues(), value.type()));
        } else if (value instanceof JavaObject) {
            TypeStore.setFieldToStore(cast.owner, cast.name, cast.desc, instance,
                    new AbstractMap.SimpleEntry<>(MethodExecutor.convert(MethodExecutor.value(value), cast.desc), value.type()));
        }
        f.context.provider.setField(cast.owner, cast.name, cast.desc, instance, MethodExecutor.convert(MethodExecutor.value(value), cast.desc), f.context);
    }

    private static Object defaultOrConvertPrimitive(int sort, Object rawValue) {
        switch (sort) {
            case Type.BOOLEAN:
                if (rawValue instanceof Boolean) {
                    return rawValue;
                }
                return rawValue instanceof Number && ((Number) rawValue).intValue() != 0;
            case Type.CHAR:
                if (rawValue instanceof Character) {
                    return rawValue;
                }
                return rawValue instanceof Number ? (char) ((Number) rawValue).intValue() : '\u0000';
            case Type.BYTE:
                return rawValue instanceof Number ? ((Number) rawValue).byteValue() : (byte) 0;
            case Type.SHORT:
                return rawValue instanceof Number ? ((Number) rawValue).shortValue() : (short) 0;
            case Type.INT:
                return rawValue instanceof Number ? ((Number) rawValue).intValue() : 0;
            case Type.FLOAT:
                return rawValue instanceof Number ? ((Number) rawValue).floatValue() : 0.0F;
            case Type.LONG:
                return rawValue instanceof Number ? ((Number) rawValue).longValue() : 0L;
            case Type.DOUBLE:
                return rawValue instanceof Number ? ((Number) rawValue).doubleValue() : 0.0D;
            default:
                return rawValue;
        }
    }
}
