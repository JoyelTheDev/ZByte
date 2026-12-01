package dev.joyel.zbyte.matcher;

import dev.joyel.zbyte.utils.TransformerHelper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

public class InvocationStep implements Step {
    private final int opcode;
    private final String owner;
    private final String name;
    private final String desc;
    private final boolean basic;

    public InvocationStep(int opcode, String owner, String name, String desc, boolean basic) {
        this.opcode = opcode;
        this.owner = owner;
        this.name = name;
        this.desc = desc;
        this.basic = basic;
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        if (opcode != -1 && now.getOpcode() != opcode) {
            return null;
        }
        if (!(now instanceof MethodInsnNode)) {
            return null;
        }
        MethodInsnNode methodInsnNode = (MethodInsnNode) now;
        boolean ownerMatches = owner == null || methodInsnNode.owner.equals(owner);
        boolean nameMatches = name == null || methodInsnNode.name.equals(name);
        boolean descMatches = desc == null || (basic ? TransformerHelper.basicType(methodInsnNode.desc) : methodInsnNode.desc).equals(desc);
        if (!ownerMatches || !nameMatches || !descMatches) {
            return null;
        }
        return now.getNext();
    }
}
