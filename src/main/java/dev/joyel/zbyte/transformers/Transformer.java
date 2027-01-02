package dev.joyel.zbyte.transformers;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import dev.joyel.zbyte.ZByte;
import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.exceptions.*;
import com.javadeobfuscator.javavm.*;
import com.javadeobfuscator.javavm.exceptions.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public abstract class Transformer<T extends TransformerConfig> implements Opcodes {

    protected Map<String, ClassNode> classes;
    protected Map<String, ClassNode> classpath;
    protected Map<ClassNode, ClassReader> readers;

    private ZByte deobfuscator;
    private T config;

    protected final Logger logger = LoggerFactory.getLogger(getClass());

    public void init(ZByte deobfuscator, TransformerConfig config, Map<String, ClassNode> classes, Map<String, ClassNode> classpath, Map<ClassNode, ClassReader> readers) {
        this.deobfuscator = deobfuscator;
        this.classes = classes;
        this.classpath = classpath;
        this.config = (T) config;
        this.readers = readers;
    }

    public T getConfig() {
        return this.config;
    }

    public Collection<ClassNode> classNodes() {
        return this.classes.values();
    }

    /**
     * @return whether some modifications were made
     * @throws WrongTransformerException If this transformer doesn't apply
     */
    public abstract boolean transform() throws Throwable, WrongTransformerException; // Throwable will be removed soon

    public ZByte getDeobfuscator() {
        return this.deobfuscator;
    }

    protected void oops(String why, Object... args) {
        logger.debug("oops: " + why, args);
    }
    protected void fail(String why, Object... args) {
        logger.error("fail: " + why, args);
    }
}
