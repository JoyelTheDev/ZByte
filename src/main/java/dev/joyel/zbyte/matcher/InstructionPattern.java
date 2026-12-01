package dev.joyel.zbyte.matcher;

import org.objectweb.asm.tree.AbstractInsnNode;

// Really crappy instruction matcher
public class InstructionPattern {

    private final Step[] steps;

    public InstructionPattern(Step... steps) {
        this.steps = steps;
    }

    public InstructionMatcher matcher(AbstractInsnNode start) {
        return new InstructionMatcher(this, start);
    }

    public Step[] getSteps() {
        return steps;
    }
}
