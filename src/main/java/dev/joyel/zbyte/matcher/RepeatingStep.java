package dev.joyel.zbyte.matcher;

import org.objectweb.asm.tree.AbstractInsnNode;

public class RepeatingStep implements Step {

    private final Step step;
    private final int min;
    private final int max;

    public RepeatingStep(Step step, int min, int max) {
        this.step = step;
        this.min = min;
        this.max = max;
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        if (max == -1) {
            int amount = 0;
            AbstractInsnNode next;
            while (true) {
                next = step.tryMatch(matcher, now);
                if (next == null) {
                    break;
                } else {
                    now = next;
                }
                amount++;
            }
            return (min == -1 || amount >= min) ? now : null;
        } else {
            AbstractInsnNode next;
            for (int i = 0; i < max; i++) {
                next = step.tryMatch(matcher, now);
                if (next == null) {
                    if (min != -1 && i >= min) return now;
                    return null;
                } else {
                    now = next;
                }
            }
            return now;
        }
    }
}
