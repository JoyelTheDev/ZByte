package dev.joyel.zbyte.matcher;

import org.objectweb.asm.tree.AbstractInsnNode;

public class OptionalStep implements Step {
    private final Step step;

    public OptionalStep(Step step) {
        this.step = step;
    }

    public OptionalStep(Step... steps) {
        this.step = new MultiStep(steps);
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        AbstractInsnNode next = step.tryMatch(matcher, now);
        if (next != null) {
            return next;
        }
        // no progress was made
        return now;
    }
}
