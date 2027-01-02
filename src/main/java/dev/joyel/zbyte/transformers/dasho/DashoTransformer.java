package dev.joyel.zbyte.transformers.dasho;

import java.util.List;
import java.util.stream.Stream;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.ComposedTransformer;

public class DashoTransformer extends ComposedTransformer<TransformerConfig> {

    @Override
    protected List<TransformerConfig> pipeline() {
        return Stream.of(
                TamperObfuscationTransformer.class,
                FakeExceptionTransformer.class,
                FlowObfuscationTransformer.class,
                StringEncryptionTransformer.class
        ).map(TransformerConfig::configFor).toList();
    }
}
