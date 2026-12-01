package dev.joyel.zbyte.matcher;

import org.objectweb.asm.tree.AbstractInsnNode;

public class OrStep implements Step {
    private final Step[] steps;

    public OrStep(Step... steps) {
        this.steps = steps;
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        for (Step step : steps) {
            AbstractInsnNode next = step.tryMatch(matcher, now);
            if (next != null) {
                return next;
            }
        }
        return null;
    }
}
