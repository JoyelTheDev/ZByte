package dev.joyel.zbyte.rules.zelix;

import dev.joyel.zbyte.*;
import dev.joyel.zbyte.rules.*;
import dev.joyel.zbyte.transformers.*;
import dev.joyel.zbyte.transformers.zelix.*;
import dev.joyel.zbyte.utils.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.lang.reflect.Modifier;
import java.util.*;

public class RuleReflectionDecryptor implements Rule, Opcodes {
    @Override
    public String getDescription() {
        return "Zelix Klassmaster mostly likely uses a separate class to deobfuscate reflection calls. This class can be easily identified";
    }

    @Override
    public String test(ZByte deobfuscator) {
        for (ClassNode classNode : deobfuscator.getClasses().values()) {
        	boolean isZKM = true;
        	
        	isZKM = isZKM && TransformerHelper.findFieldNodes(classNode, null, "[Ljava/lang/Object;").size() >= 1;
        	isZKM = isZKM && TransformerHelper.findFieldNodes(classNode, null, "[Ljava/lang/String;").size() >= 3;
        	
        	MethodNode deobfuscateMethod = TransformerHelper.findMethodNode(classNode, null, "(J)Ljava/lang/reflect/Method;");
        	MethodNode deobfuscateMethod2 = TransformerHelper.findMethodNode(classNode, null, "(JJ)Ljava/lang/reflect/Method;");
        	
        	boolean mpc = false;
        	if (deobfuscateMethod == null) {
        		if (deobfuscateMethod2 != null) {
        			deobfuscateMethod = deobfuscateMethod2;
        			mpc = true;
        		} else
        			continue;
        	}
        	
        	if(!Modifier.isStatic(deobfuscateMethod.access) || deobfuscateMethod.instructions == null)
        		continue;
        	
        	isZKM = isZKM && TransformerHelper.containsInvokeStatic(deobfuscateMethod, "java/lang/Long", "parseLong", "(Ljava/lang/String;I)J");
        	isZKM = isZKM && TransformerHelper.containsInvokeVirtual(deobfuscateMethod, "java/lang/Class", "getSuperclass", "()Ljava/lang/Class;");
        	isZKM = isZKM && TransformerHelper.containsInvokeVirtual(deobfuscateMethod, "java/lang/Class", "getInterfaces", "()[Ljava/lang/Class;");
        	
        	if (isZKM) {
        		return "Found possible reflection deobfuscation class: " + classNode.name + (mpc ? " (most likely contains method parameter changes)" : "");
        	}
        }
        
        return null;
    }

    @Override
    public Collection<Class<? extends Transformer<?>>> getRecommendTransformers() {
        return Collections.singletonList(ReflectionObfuscationTransformer.class);
    }
}
