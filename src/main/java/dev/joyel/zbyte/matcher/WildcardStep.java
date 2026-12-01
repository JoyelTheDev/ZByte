package dev.joyel.zbyte.matcher;

import org.objectweb.asm.tree.AbstractInsnNode;

public class WildcardStep implements Step {
    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        return now.getNext();
    }
}
