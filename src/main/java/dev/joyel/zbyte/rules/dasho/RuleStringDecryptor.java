package dev.joyel.zbyte.rules.dasho;

import dev.joyel.zbyte.*;
import dev.joyel.zbyte.rules.*;
import dev.joyel.zbyte.transformers.*;
import dev.joyel.zbyte.transformers.dasho.string.*;
import dev.joyel.zbyte.utils.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.util.*;

public class RuleStringDecryptor implements Rule {
    @Override
    public String getDescription() {
        return "Dash-O string decryption can be identified by a function whose name belongs to a method within the JDK. " +
                "It takes at least one int and one string parameter.";
    }

    @Override
    public String test(ZByte deobfuscator) {
        for (ClassNode classNode : deobfuscator.getClasses().values()) {
            for (MethodNode methodNode : classNode.methods) {
                boolean isDashO = true;

                Type[] argTypes;
                try {
                    argTypes = Type.getArgumentTypes(methodNode.desc);
                } catch (IllegalArgumentException ex) {
                    if (deobfuscator.getConfig().isDebugRulesAnalyzer()) {
                        String message = "Encountered illegal method desc at " + classNode.name + " " + methodNode.name + methodNode.desc;
                        new IllegalArgumentException(message, ex).printStackTrace();
                    }
                    continue;
                }

                isDashO = isDashO && TransformerHelper.hasArgumentTypes(argTypes, Type.INT_TYPE, Type.getObjectType("java/lang/String"));
                isDashO = isDashO && TransformerHelper.containsInvokeVirtual(methodNode, "java/lang/String", "toCharArray", "()[C");
                isDashO = isDashO && TransformerHelper.containsInvokeVirtual(methodNode, "java/lang/String", "intern", "()Ljava/lang/String;");
                isDashO = isDashO && TransformerHelper.countOccurencesOf(methodNode, IAND) > 0;
                isDashO = isDashO && TransformerHelper.countOccurencesOf(methodNode, IXOR) > 0;

                if (!isDashO) {
                    continue;
                }

                return "Found possible string decryption class " + classNode.name;
            }
        }

        return null;
    }

    @Override
    public Collection<Class<? extends Transformer<?>>> getRecommendTransformers() {
        return Arrays.asList(dev.joyel.zbyte.transformers.dasho.StringEncryptionTransformer.class,
        	StringEncryptionTransformer.class);
    }
}
