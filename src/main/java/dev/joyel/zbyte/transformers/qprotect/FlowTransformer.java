package dev.joyel.zbyte.transformers.qprotect;

import java.util.ArrayDeque;
import java.util.Deque;

import dev.joyel.zbyte.transformers.Transformer;
import dev.joyel.zbyte.config.TransformerConfig;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.Frame;

public class FlowTransformer extends Transformer<TransformerConfig> {

    private int jumps;

    @Override
    public boolean transform() {
        jumps = 0;
        int handlers = 0;
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn : method.instructions.toArray()) {
                    flatten(method, insn);
                }
                handlers += method.tryCatchBlocks.size();
                method.tryCatchBlocks.removeIf(block -> rethrows(block));
                handlers -= method.tryCatchBlocks.size();
                removeDeadCode(node, method);
            }
        }
        logger.info("Flattened {} dispatcher jumps and removed {} rethrow handlers", jumps, handlers);
        return jumps + handlers > 0;
    }

    private void flatten(MethodNode method, AbstractInsnNode push) {
        Integer key = constant(push);
        if (key == null) {
            return;
        }
        AbstractInsnNode next = push.getNext();
        AbstractInsnNode entry = next instanceof JumpInsnNode jump && jump.getOpcode() == GOTO ? jump.label
                : next instanceof LabelNode ? next : null;
        if (entry == null) {
            return;
        }
        Deque<Integer> stack = new ArrayDeque<>();
        stack.push(key);
        AbstractInsnNode insn = real(entry);
        for (int steps = 0; insn != null && steps < 16; steps++, insn = real(insn.getNext())) {
            Integer value = constant(insn);
            if (value != null) {
                stack.push(value);
            } else if ((insn.getOpcode() == IMUL || insn.getOpcode() == IXOR || insn.getOpcode() == IADD || insn.getOpcode() == ISUB)
                    && stack.size() > 1) {
                int b = stack.pop();
                int a = stack.pop();
                stack.push(insn.getOpcode() == IMUL ? a * b : insn.getOpcode() == IXOR ? a ^ b : insn.getOpcode() == IADD ? a + b : a - b);
            } else if (stack.size() == 1 && insn instanceof TableSwitchInsnNode table) {
                int selected = stack.pop();
                redirect(method, push, next, selected >= table.min && selected <= table.max ? table.labels.get(selected - table.min) : table.dflt);
                return;
            } else if (stack.size() == 1 && insn instanceof LookupSwitchInsnNode lookup) {
                int index = lookup.keys.indexOf(stack.pop());
                redirect(method, push, next, index >= 0 ? lookup.labels.get(index) : lookup.dflt);
                return;
            } else {
                return;
            }
        }
    }

    private void redirect(MethodNode method, AbstractInsnNode push, AbstractInsnNode next, LabelNode target) {
        if (next.getOpcode() == GOTO) {
            method.instructions.remove(next);
        }
        method.instructions.set(push, new JumpInsnNode(GOTO, target));
        jumps++;
    }

    private static AbstractInsnNode real(AbstractInsnNode insn) {
        while (insn != null && insn.getOpcode() < 0) {
            insn = insn.getNext();
        }
        return insn;
    }

    private static Integer constant(AbstractInsnNode insn) {
        return insn instanceof LdcInsnNode ldc && ldc.cst instanceof Integer value ? value : null;
    }

    private static boolean rethrows(TryCatchBlockNode block) {
        AbstractInsnNode first = real(block.handler);
        return first != null && first.getOpcode() == ATHROW;
    }

    private void removeDeadCode(ClassNode node, MethodNode method) {
        if (method.instructions.size() == 0) {
            return;
        }
        Frame<?>[] frames;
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
