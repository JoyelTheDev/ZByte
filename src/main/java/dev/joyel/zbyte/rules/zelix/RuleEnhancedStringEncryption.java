package dev.joyel.zbyte.rules.zelix;

import dev.joyel.zbyte.*;
import dev.joyel.zbyte.rules.*;
import dev.joyel.zbyte.transformers.*;
import dev.joyel.zbyte.transformers.zelix.StringEncryptionTransformer;
import dev.joyel.zbyte.transformers.zelix.string.*;
import dev.joyel.zbyte.utils.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.lang.reflect.*;
import java.util.*;

public class RuleEnhancedStringEncryption implements Rule, Opcodes {
    @Override
    public String getDescription() {
        return "Zelix Klassmaster has several modes of string encryption. " +
                "This mode is similar to the simple mode, but adds an additional layer of decryption by " +
                "calling a method with signature (II)Ljava/lang/String;";
    }

    @Override
    public String test(ZByte deobfuscator) {
        if (new RuleSuspiciousClinit().test(deobfuscator) == null) {
            return null;
        }
        if (new RuleMethodParameterChangeStringEncryption().test(deobfuscator) != null) {
            return null;
        }

        for (ClassNode classNode : deobfuscator.getClasses().values()) {
            MethodNode enhanced = TransformerHelper.findMethodNode(classNode, null, "(II)Ljava/lang/String;");
            if (enhanced == null || enhanced.instructions == null) {
                continue;
            }
            if (!Modifier.isStatic(enhanced.access)) {
                continue;
            }

            boolean isEnhanced = true;

            isEnhanced = isEnhanced && TransformerHelper.containsInvokeVirtual(enhanced, "java/lang/String", "intern", "()Ljava/lang/String;");
            isEnhanced = isEnhanced && TransformerHelper.containsInvokeVirtual(enhanced, "java/lang/String", "toCharArray", "()[C");
            isEnhanced = isEnhanced && TransformerHelper.countOccurencesOf(enhanced, AALOAD) > 0;
            isEnhanced = isEnhanced && TransformerHelper.countOccurencesOf(enhanced, AASTORE) > 0;
            isEnhanced = isEnhanced && TransformerHelper.countOccurencesOf(enhanced, TABLESWITCH) > 0;
            isEnhanced = isEnhanced && TransformerHelper.countOccurencesOf(enhanced, IXOR) > 0;
            isEnhanced = isEnhanced && TransformerHelper.countOccurencesOf(enhanced, IREM) > 0;

            if (isEnhanced) {
                return "Found potential enhanced string encrypted class " + classNode.name;
            }
        }

        return null;
    }

    @Override
    public Collection<Class<? extends Transformer<?>>> getRecommendTransformers() {
        return Arrays.asList(StringEncryptionTransformer.class, EnhancedStringEncryptionTransformer.class);
    }
}
