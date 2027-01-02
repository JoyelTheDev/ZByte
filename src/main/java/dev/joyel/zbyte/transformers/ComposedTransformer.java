package dev.joyel.zbyte.transformers;

import java.util.List;

import dev.joyel.zbyte.config.TransformerConfig;

public abstract class ComposedTransformer<T extends TransformerConfig> extends Transformer<T> {

    protected abstract List<TransformerConfig> pipeline();

    @Override
    public boolean transform() throws Throwable {
        boolean changed = false;
        for (TransformerConfig config : pipeline()) {
            logger.info("Running {}", config.getImplementation().getSimpleName());
            changed |= getDeobfuscator().runFromConfig(config);
        }
        return changed;
    }
}
