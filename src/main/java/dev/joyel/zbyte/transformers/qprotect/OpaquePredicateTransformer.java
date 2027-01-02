package dev.joyel.zbyte.transformers.qprotect;

import dev.joyel.zbyte.analyzer.ArrayTracker;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.Transformer;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public class OpaquePredicateTransformer extends Transformer<TransformerConfig> {

    private record Xor(int size, Set<AbstractInsnNode> symbols, int constant) implements Value {
        @Override
        public int getSize() {
            return size;
        }
    }

    private static final class XorInterpreter extends Interpreter<Xor> {

        private final Set<AbstractInsnNode> once;

        XorInterpreter(Set<AbstractInsnNode> once) {
            super(ASM9);
            this.once = once;
        }

        private static Xor unknown(int size) {
            return new Xor(size, null, 0);
        }

        @Override
        public Xor newValue(Type type) {
            return type == Type.VOID_TYPE ? null : unknown(type == null ? 1 : type.getSize());
        }

        @Override
        public Xor newOperation(AbstractInsnNode insn) {
            Integer constant = ArrayTracker.constant(insn);
            if (constant != null) {
                return new Xor(1, Set.of(), constant);
            }
            int opcode = insn.getOpcode();
            boolean wide = opcode == LCONST_0 || opcode == LCONST_1 || opcode == DCONST_0 || opcode == DCONST_1
                    || insn instanceof LdcInsnNode ldc && (ldc.cst instanceof Long || ldc.cst instanceof Double)
                    || insn instanceof FieldInsnNode field && Type.getType(field.desc).getSize() == 2;
            return unknown(wide ? 2 : 1);
        }

        @Override
        public Xor copyOperation(AbstractInsnNode insn, Xor value) {
            return value;
        }

        @Override
        public Xor unaryOperation(AbstractInsnNode insn, Xor value) {
            int opcode = insn.getOpcode();
            boolean wide = opcode == LNEG || opcode == DNEG || opcode == I2L || opcode == I2D || opcode == L2D
                    || opcode == F2L || opcode == F2D || opcode == D2L
                    || opcode == GETFIELD && Type.getType(((FieldInsnNode) insn).desc).getSize() == 2;
            return unknown(wide ? 2 : 1);
        }

        @Override
        public Xor binaryOperation(AbstractInsnNode insn, Xor first, Xor second) {
            int opcode = insn.getOpcode();
            if (opcode == IXOR && first.symbols != null && second.symbols != null) {
                Set<AbstractInsnNode> symbols = new HashSet<>(first.symbols);
                for (AbstractInsnNode symbol : second.symbols) {
                    if (!symbols.remove(symbol)) {
                        symbols.add(symbol);
                    }
                }
                return new Xor(1, symbols, first.constant ^ second.constant);
            }
            boolean wide = opcode == LALOAD || opcode == DALOAD || opcode >= IADD && opcode <= LXOR
                    && (first.size == 2 && opcode != LCMP);
            return unknown(wide ? 2 : 1);
        }

        @Override
        public Xor ternaryOperation(AbstractInsnNode insn, Xor first, Xor second, Xor third) {
            return null;
        }

        @Override
        public Xor naryOperation(AbstractInsnNode insn, List<? extends Xor> values) {
            if (insn instanceof MethodInsnNode call) {
                if (call.owner.equals("java/lang/System") && call.name.equals("identityHashCode") && once.contains(insn)) {
                    return new Xor(1, Set.of(insn), 0);
                }
                return newValue(Type.getReturnType(call.desc));
            }
            if (insn instanceof InvokeDynamicInsnNode indy) {
                return newValue(Type.getReturnType(indy.desc));
            }
            return unknown(1);
        }

        @Override
        public void returnOperation(AbstractInsnNode insn, Xor value, Xor expected) {
        }

        @Override
        public Xor merge(Xor first, Xor second) {
            return first.equals(second) ? first : unknown(Math.min(first.size, second.size));
        }
    }

    private int branches;

    @Override
    public boolean transform() {
        branches = 0;
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                if (method.instructions.size() == 0) {
                    continue;
                }
                int before;
                do {
                    before = branches;
                    threadJumps(method);
                    foldXor(node, method);
                    foldSameDestination(method);
                    removeDeadCode(node, method);
                } while (branches > before);
            }
        }
        logger.info("Removed {} fake branches", branches);
        return branches > 0;
    }

    private static AbstractInsnNode real(AbstractInsnNode insn) {
        while (insn != null && insn.getOpcode() < 0) {
            insn = insn.getNext();
        }
        return insn;
    }

    private static LabelNode last(LabelNode label) {
        Set<LabelNode> seen = new HashSet<>();
        while (seen.add(label) && real(label) instanceof JumpInsnNode jump && jump.getOpcode() == GOTO) {
            label = jump.label;
        }
        return label;
    }

    private static void threadJumps(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof JumpInsnNode jump) {
                jump.label = last(jump.label);
                AbstractInsnNode destination = real(jump.label);
                if (jump.getOpcode() == GOTO && destination != null && destination.getOpcode() == RETURN) {
                    method.instructions.set(jump, new InsnNode(RETURN));
                }
            } else if (insn instanceof TableSwitchInsnNode table) {
                table.dflt = last(table.dflt);
                table.labels.replaceAll(OpaquePredicateTransformer::last);
            } else if (insn instanceof LookupSwitchInsnNode lookup) {
                lookup.dflt = last(lookup.dflt);
                lookup.labels.replaceAll(OpaquePredicateTransformer::last);
            }
        }
    }

    private void foldXor(ClassNode node, MethodNode method) {
        Set<AbstractInsnNode> once = new HashSet<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof JumpInsnNode || insn instanceof TableSwitchInsnNode || insn instanceof LookupSwitchInsnNode) {
                break;
            }
            once.add(insn);
        }
        Frame<Xor>[] frames;
        try {
            frames = new Analyzer<>(new XorInterpreter(once)).analyze(node.name, method);
        } catch (AnalyzerException e) {
            logger.debug("Cannot analyze {}.{}{}", node.name, method.name, method.desc, e);
            return;
        }
        AbstractInsnNode[] instructions = method.instructions.toArray();
        for (int i = 0; i < instructions.length; i++) {
            if (frames[i] == null || !(instructions[i] instanceof JumpInsnNode jump)) {
                continue;
            }
            int opcode = jump.getOpcode();
            int operands = opcode >= IFEQ && opcode <= IFLE ? 1 : opcode >= IF_ICMPEQ && opcode <= IF_ICMPLE ? 2 : 0;
            if (operands == 0) {
                continue;
            }
            Xor top = frames[i].getStack(frames[i].getStackSize() - 1);
            Xor below = operands == 2 ? frames[i].getStack(frames[i].getStackSize() - 2) : new Xor(1, Set.of(), 0);
            if (top.symbols == null || below.symbols == null || !top.symbols.equals(below.symbols)
                    || !top.symbols.isEmpty() && opcode != IFEQ && opcode != IFNE && opcode != IF_ICMPEQ && opcode != IF_ICMPNE) {
                continue;
            }
            if (operands == 1 && !top.symbols.isEmpty()) {
                continue;
            }
            int a = operands == 2 ? below.constant : top.constant;
            int b = operands == 2 ? top.constant : 0;
            boolean taken = switch (operands == 2 ? opcode - (IF_ICMPEQ - IFEQ) : opcode) {
                case IFEQ -> a == b;
                case IFNE -> a != b;
                case IFLT -> a < b;
                case IFGE -> a >= b;
                case IFGT -> a > b;
                default -> a <= b;
            };
            InsnList replacement = new InsnList();
            for (int pop = 0; pop < operands; pop++) {
                replacement.add(new InsnNode(POP));
            }
            if (taken) {
                replacement.add(new JumpInsnNode(GOTO, jump.label));
            }
            method.instructions.insert(jump, replacement);
            method.instructions.remove(jump);
            method.maxStack++;
            branches++;
        }
    }

    private void foldSameDestination(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof JumpInsnNode jump)) {
                continue;
            }
            AbstractInsnNode following = real(jump.getNext());
            AbstractInsnNode destination = real(jump.label);
            if (following instanceof JumpInsnNode next && next.getOpcode() == GOTO) {
                following = real(next.label);
            }
            if (following != destination) {
                continue;
            }
            int opcode = jump.getOpcode();
            if (opcode == GOTO) {
                if (real(jump.getNext()) == destination) {
                    method.instructions.remove(jump);
                    branches++;
                }
            } else {
                method.instructions.set(jump, new InsnNode(opcode >= IF_ICMPEQ && opcode <= IF_ACMPNE ? POP2 : POP));
                branches++;
            }
        }
    }

    private void removeDeadCode(ClassNode node, MethodNode method) {
        Frame<BasicValue>[] frames;
        try {
            frames = new Analyzer<>(new BasicInterpreter()).analyze(node.name, method);
        } catch (AnalyzerException e) {
            logger.debug("Keeping dead code in {}.{}{}", node.name, method.name, method.desc, e);
            return;
        }
        AbstractInsnNode[] instructions = method.instructions.toArray();
        for (int i = 0; i < instructions.length; i++) {
            if (frames[i] == null && !(instructions[i] instanceof LabelNode)) {
                method.instructions.remove(instructions[i]);
            }
        }
        method.tryCatchBlocks.removeIf(block -> real(block.start) == real(block.end));
    }
}
