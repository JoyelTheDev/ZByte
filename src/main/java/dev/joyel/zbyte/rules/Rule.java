package dev.joyel.zbyte.rules;

import dev.joyel.zbyte.*;
import dev.joyel.zbyte.transformers.*;
import org.objectweb.asm.*;

import java.util.*;

public interface Rule extends Opcodes {
    String getDescription();

    String test(ZByte deobfuscator);

    Collection<Class<? extends Transformer<?>>> getRecommendTransformers();
}
