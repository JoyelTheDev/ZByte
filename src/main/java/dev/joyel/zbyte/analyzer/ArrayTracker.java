package dev.joyel.zbyte.analyzer;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import dev.joyel.zbyte.utils.Utils;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Interpreter;
import org.objectweb.asm.tree.analysis.Value;

public final class ArrayTracker extends Interpreter<ArrayTracker.Tracked> implements Opcodes {

    public record Tracked(int size, Integer constant, Set<AbstractInsnNode> arrays, boolean exact) implements Value {
        @Override
        public int getSize() {
            return size;
        }
    }

    public final Set<AbstractInsnNode> escaped = new HashSet<>();

    public ArrayTracker() {
        super(ASM9);
    }

    public static Integer constant(AbstractInsnNode insn) {
        return Utils.isInteger(insn) ? (Integer) Utils.getIntValue(insn) : null;
    }

    private static Tracked plain(int size) {
        return new Tracked(size, null, Set.of(), false);
    }

    private void escape(Tracked value) {
        escaped.addAll(value.arrays);
    }

    @Override
    public Tracked newValue(Type type) {
        return type == Type.VOID_TYPE ? null : plain(type == null ? 1 : type.getSize());
    }

    @Override
    public Tracked newOperation(AbstractInsnNode insn) {
        int opcode = insn.getOpcode();
        boolean wide = opcode == LCONST_0 || opcode == LCONST_1 || opcode == DCONST_0 || opcode == DCONST_1
                || insn instanceof LdcInsnNode ldc && (ldc.cst instanceof Long || ldc.cst instanceof Double)
                || insn instanceof org.objectweb.asm.tree.FieldInsnNode field && Type.getType(field.desc).getSize() == 2;
        return new Tracked(wide ? 2 : 1, constant(insn), Set.of(), false);
    }

    @Override
    public Tracked copyOperation(AbstractInsnNode insn, Tracked value) {
        return value;
    }

    @Override
    public Tracked unaryOperation(AbstractInsnNode insn, Tracked value) {
        int opcode = insn.getOpcode();
        if (opcode == CHECKCAST && ((TypeInsnNode) insn).desc.equals("[Ljava/lang/Object;")) {
            return value;
        }
        escape(value);
        if (opcode == ANEWARRAY && ((TypeInsnNode) insn).desc.equals("java/lang/Object") && value.constant != null && value.constant >= 0) {
            return new Tracked(1, value.constant, Set.of(insn), true);
        }
        boolean wide = switch (opcode) {
            case LNEG, DNEG, I2L, I2D, L2D, F2L, F2D, D2L -> true;
            case GETFIELD -> Type.getType(((org.objectweb.asm.tree.FieldInsnNode) insn).desc).getSize() == 2;
            default -> false;
        };
        return plain(wide ? 2 : 1);
    }

    @Override
    public Tracked binaryOperation(AbstractInsnNode insn, Tracked first, Tracked second) {
        int opcode = insn.getOpcode();
        if (opcode != AALOAD || !first.exact || second.constant == null || second.constant < 0 || second.constant >= first.constant) {
            escape(first);
        }
        escape(second);
        boolean wide = switch (opcode) {
            case LALOAD, DALOAD, LADD, LSUB, LMUL, LDIV, LREM, LSHL, LSHR, LUSHR, LAND, LOR, LXOR, DADD, DSUB, DMUL, DDIV, DREM -> true;
            default -> false;
        };
        return plain(wide ? 2 : 1);
    }

    @Override
    public Tracked ternaryOperation(AbstractInsnNode insn, Tracked array, Tracked index, Tracked value) {
        if (insn.getOpcode() != AASTORE || !array.exact || index.constant == null || index.constant < 0 || index.constant >= array.constant) {
            escape(array);
        }
        escape(value);
        return null;
    }

    @Override
    public Tracked naryOperation(AbstractInsnNode insn, List<? extends Tracked> values) throws AnalyzerException {
        values.forEach(this::escape);
        Type type = insn instanceof org.objectweb.asm.tree.MethodInsnNode call ? Type.getReturnType(call.desc)
                : insn instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode indy ? Type.getReturnType(indy.desc) : null;
        return newValue(type);
    }

    @Override
    public void returnOperation(AbstractInsnNode insn, Tracked value, Tracked expected) {
        escape(value);
    }

    @Override
    public Tracked merge(Tracked first, Tracked second) {
        if (first.equals(second)) {
            return first;
        }
        Set<AbstractInsnNode> arrays = new HashSet<>(first.arrays);
        arrays.addAll(second.arrays);
        Integer constant = Objects.equals(first.constant, second.constant) && first.exact == second.exact ? first.constant : null;
        if (!first.arrays.equals(second.arrays) || first.exact != second.exact) {
            escaped.addAll(arrays);
            constant = null;
        }
        return new Tracked(Math.min(first.size, second.size), constant, arrays, false);
    }
}
