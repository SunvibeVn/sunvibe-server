package vn.sunvibe.config.web;

import org.springframework.stereotype.Component;

import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.deser.BeanDeserializerBuilder;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.module.SimpleModule;

/**
 * The value of a field a request body does not declare is ignored, and passed over while the body is read. JSON that is
 * not well formed is refused there too; only a text is not decoded, so one with a surrogate in UTF-8 bytes is ignored as
 * well.
 * <p>
 * Boot adds the module to the application's JSON mapper, so it holds for the converters built from that mapper too. One
 * that refuses an unknown field ({@code FAIL_ON_UNKNOWN_PROPERTIES} on a rebuilt mapper, not on a reader) is not changed,
 * or it would ignore the field. {@code UnknownFieldTest} holds both for every request body.
 */
@Component
public class UnknownFieldModule extends SimpleModule {

    public UnknownFieldModule() {
        super("unknown-field");
        setDeserializerModifier(new ValueDeserializerModifier() {
            @Override
            public BeanDeserializerBuilder updateBuilder(DeserializationConfig config, BeanDescription.Supplier bean,
                    BeanDeserializerBuilder builder) {
                if (!config.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)) {
                    builder.setIgnoreUnknownProperties(true);
                }
                return builder;
            }
        });
    }
}
