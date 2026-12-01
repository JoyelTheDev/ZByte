package dev.joyel.zbyte.rules.zelix;

import dev.joyel.zbyte.*;
import dev.joyel.zbyte.rules.*;
import dev.joyel.zbyte.transformers.*;
import dev.joyel.zbyte.utils.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.util.*;

public class RuleSuspiciousClinit implements Rule, Opcodes {
    @Override
    public String getDescription() {
        return "Zelix Klassmaster typically embeds decryption code in <clinit>. This sample may have been obfuscated with Zelix Klassmaster";
    }

    @Override
    public String test(ZByte deobfuscator) {
        for (ClassNode classNode : deobfuscator.getClasses().values()) {
            MethodNode clinit = TransformerHelper.findClinit(classNode);
            if (clinit == null || clinit.instructions == null) {
                continue;
            }

            boolean isZKM = true;

            isZKM = isZKM && TransformerHelper.containsInvokeVirtual(clinit, "java/lang/String", "intern", "()Ljava/lang/String;");
            isZKM = isZKM && TransformerHelper.containsInvokeVirtual(clinit, "java/lang/String", "toCharArray", "()[C");
            isZKM = isZKM && TransformerHelper.countOccurencesOf(clinit, TABLESWITCH) > 0;
            isZKM = isZKM && TransformerHelper.countOccurencesOf(clinit, IXOR) > 0;
            isZKM = isZKM && TransformerHelper.countOccurencesOf(clinit, IREM) > 0;

            if (isZKM) {
                return "Found suspicious <clinit> in " + classNode.name;
            }
            
            boolean isZKMDES = true;
            
            isZKMDES = isZKMDES && TransformerHelper.containsInvokeVirtual(clinit, "java/lang/String", "intern", "()Ljava/lang/String;");
            isZKMDES = isZKMDES && TransformerHelper.containsInvokeVirtual(clinit, "javax/crypto/SecretKeyFactory", "generateSecret", "(Ljava/security/spec/KeySpec;)Ljavax/crypto/SecretKey;");
            isZKMDES = isZKMDES && TransformerHelper.containsInvokeVirtual(clinit, "javax/crypto/Cipher", "init", "(ILjava/security/Key;Ljava/security/spec/AlgorithmParameterSpec;)V");
            isZKMDES = isZKMDES && TransformerHelper.countOccurencesOf(clinit, AASTORE) > 0;
            isZKMDES = isZKMDES && TransformerHelper.countOccurencesOf(clinit, LSHL) > 0;
            isZKMDES = isZKMDES && TransformerHelper.countOccurencesOf(clinit, DUP_X1) > 0;
            isZKMDES = isZKMDES && TransformerHelper.countOccurencesOf(clinit, LUSHR) > 0;
            
            if (isZKMDES) {
                return "Found suspicious <clinit> in " + classNode.name + " (DES cipher encryption detected)";
            }
        }

        return null;
    }

    @Override
    public Collection<Class<? extends Transformer<?>>> getRecommendTransformers() {
        return null;
    }
}
