package dev.joyel.zbyte.matcher;

import dev.joyel.zbyte.utils.Utils;
import org.objectweb.asm.tree.AbstractInsnNode;

public class MultiStep implements Step {
    private final Step[] steps;

    public MultiStep(Step... steps) {
        this.steps = steps;
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        for (Step step : steps) {
            while (!Utils.isInstruction(now)) now = now.getNext();
            if (now == null) {
                return null;
            }

            AbstractInsnNode next = step.tryMatch(matcher, now);
            if (next == null) {
                return null;
            }
            now = next;
        }
        return now;
    }
}
