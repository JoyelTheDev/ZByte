package dev.joyel.zbyte.transformers.qprotect;

import java.util.List;
import java.util.stream.Stream;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.ComposedTransformer;

@TransformerConfig.ConfigOptions(configClass = QProtectTransformer.Config.class)
public class QProtectTransformer extends ComposedTransformer<QProtectTransformer.Config> {

    public static class Config extends TransformerConfig {
        private boolean allowExecution;

        public Config() {
            super(QProtectTransformer.class);
        }

        public boolean isAllowExecution() {
            return allowExecution;
        }

        public void setAllowExecution(boolean allowExecution) {
            this.allowExecution = allowExecution;
        }
    }

    @Override
    protected List<TransformerConfig> pipeline() {
        ResolveTransformer.Config resolve = new ResolveTransformer.Config();
        resolve.setAllowExecution(getConfig().isAllowExecution());
        return Stream.concat(Stream.of(resolve), Stream.of(
                FlowTransformer.class,
                OpaquePredicateTransformer.class,
                CleanupTransformer.class,
                OpaquePredicateTransformer.class,
                ReturnValueTransformer.class,
                CleanupTransformer.class,
                JunkTransformer.class,
                CleanupTransformer.class
        ).map(TransformerConfig::configFor)).toList();
    }
}
