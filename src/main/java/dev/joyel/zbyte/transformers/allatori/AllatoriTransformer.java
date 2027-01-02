package dev.joyel.zbyte.transformers.allatori;

import java.util.List;
import java.util.stream.Stream;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.ComposedTransformer;

public class AllatoriTransformer extends ComposedTransformer<TransformerConfig> {

    @Override
    protected List<TransformerConfig> pipeline() {
        return Stream.of(
                StringEncryptionTransformer.class,
                FlowObfuscationTransformer.class
        ).map(TransformerConfig::configFor).toList();
    }
}
