package dev.joyel.zbyte.rules.zelix;

import dev.joyel.zbyte.*;
import dev.joyel.zbyte.rules.*;
import dev.joyel.zbyte.transformers.*;
import dev.joyel.zbyte.transformers.zelix.StringEncryptionTransformer;
import dev.joyel.zbyte.transformers.zelix.string.*;

import java.util.*;

public class RuleSimpleStringEncryption implements Rule {
    @Override
    public String getDescription() {
        return "Zelix Klassmaster has several modes of string encryption. " +
                "This mode replaces string literals with a static string or string array, which are decrypted in <clinit> " +
                "Note that this mode does not generate a method with signature (II)Ljava/lang/String;";
    }

    @Override
    public String test(ZByte deobfuscator) {
        if (new RuleEnhancedStringEncryption().test(deobfuscator) != null)
            return null;
        if (new RuleMethodParameterChangeStringEncryption().test(deobfuscator) != null)
            return null;

        return new RuleSuspiciousClinit().test(deobfuscator); // lol
    }

    @Override
    public Collection<Class<? extends Transformer<?>>> getRecommendTransformers() {
        return Arrays.asList(StringEncryptionTransformer.class, SimpleStringEncryptionTransformer.class);
    }
}
