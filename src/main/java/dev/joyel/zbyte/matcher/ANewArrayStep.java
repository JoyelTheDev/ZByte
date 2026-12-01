package dev.joyel.zbyte.matcher;

import dev.joyel.zbyte.utils.TransformerHelper;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;

public class ANewArrayStep implements Step {
    private final String type;
    private final boolean basic;

    public ANewArrayStep(String type, boolean basic) {
        this.type = type;
        this.basic = basic;
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        if (now.getOpcode() != Opcodes.ANEWARRAY) {
            return null;
        }

        TypeInsnNode typeInsnNode = (TypeInsnNode) now;
        if (!(basic ? TransformerHelper.basicType(typeInsnNode.desc) : typeInsnNode.desc).equals(type)) {
            return null;
        }
        
        return now.getNext();
    }
}
