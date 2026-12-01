package dev.joyel.zbyte.matcher;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.LdcInsnNode;

public class LoadIntStep extends OpcodeStep {
    public LoadIntStep() {
        super((a) -> 
        {
        	if(!(a instanceof LdcInsnNode))
        		return true;
        	return ((LdcInsnNode)a).cst instanceof Integer;
        },Opcodes.ICONST_M1,
                Opcodes.ICONST_0,
                Opcodes.ICONST_1,
                Opcodes.ICONST_2,
                Opcodes.ICONST_3,
                Opcodes.ICONST_4,
                Opcodes.ICONST_5,
                Opcodes.LDC,
                Opcodes.BIPUSH,
                Opcodes.SIPUSH
        );
    }
}
