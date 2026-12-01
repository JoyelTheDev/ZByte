package dev.joyel.zbyte.rules.generic;

import dev.joyel.zbyte.*;
import dev.joyel.zbyte.rules.*;
import dev.joyel.zbyte.transformers.*;
import dev.joyel.zbyte.transformers.general.removers.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.*;

import java.util.*;

public class RuleIllegalSignature implements Rule {
    @Override
    public String getDescription() {
        return "Some obfuscators will set the signature of a class/method/field to an illegal value. This may crash naive decompilers/disassemblers";
    }

    @Override
    public String test(ZByte deobfuscator) {
        for (ClassNode classNode : deobfuscator.getClasses().values()) {
            if (classNode.signature != null) {
                try {
                    CheckClassAdapter.checkClassSignature(classNode.signature);
                } catch (IllegalArgumentException ignored) {
                    return "Found illegal class signature for " + classNode.name;
                }
            }
            for (MethodNode methodNode : classNode.methods) {
                if (methodNode.signature != null) {
                    try {
                        CheckClassAdapter.checkMethodSignature(methodNode.signature);
                    } catch (IllegalArgumentException ignored) {
                        return "Found illegal method signature for " + classNode.name + " " + methodNode.name + methodNode.desc;
                    }
                }
            }
            for (FieldNode fieldNode : classNode.fields) {
                if (fieldNode.signature != null) {
                    try {
                        CheckClassAdapter.checkFieldSignature(fieldNode.signature);
                    } catch (IllegalArgumentException ignored) {
                        return "Found illegal field signature for " + classNode.name + " " + fieldNode.name + fieldNode.desc;
                    }
                }
            }
        }
        return null;
    }

    @Override
    public Collection<Class<? extends Transformer<?>>> getRecommendTransformers() {
        return Collections.singletonList(IllegalSignatureRemover.class);
    }
}
