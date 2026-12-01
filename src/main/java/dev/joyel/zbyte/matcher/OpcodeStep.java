package dev.joyel.zbyte.matcher;

import org.objectweb.asm.tree.AbstractInsnNode;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class OpcodeStep implements Step {
    private final List<Integer> wantOpcodes;
    private Function<AbstractInsnNode, Boolean> function;

    public OpcodeStep(Function<AbstractInsnNode, Boolean> function, int... opcodes) {
    	this.function = function;
        this.wantOpcodes = new ArrayList<>();
        for (int opcode : opcodes) {
            this.wantOpcodes.add(opcode);
        }
    }
    
    public OpcodeStep(int... opcodes) {
        this.wantOpcodes = new ArrayList<>();
        for (int opcode : opcodes) {
            this.wantOpcodes.add(opcode);
        }
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        if (this.wantOpcodes.contains(now.getOpcode()) && (function == null || function.apply(now))) {
            return now.getNext();
        }
        return null;
    }

    @Override
    public String toString() {
        return "OpcodeStep{" +
                "wantOpcodes=" + wantOpcodes +
                '}';
    }
}
