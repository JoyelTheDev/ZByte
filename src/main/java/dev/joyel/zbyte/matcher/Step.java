package dev.joyel.zbyte.matcher;

import org.objectweb.asm.tree.AbstractInsnNode;

public interface Step {
    AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now);
}
