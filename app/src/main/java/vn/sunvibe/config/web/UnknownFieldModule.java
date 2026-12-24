package vn.sunvibe.config.web;

import org.springframework.stereotype.Component;

import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.deser.BeanDeserializerBuilder;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.module.SimpleModule;

/**
 * The value of a field a request body does not declare is passed over while the body is read. JSON that is
 * not well formed is refused there too; only a text is not decoded, so one with a surrogate in UTF-8 bytes is ignored as
 * well.
 * <p>
 * Boot adds the module to the application's JSON mapper, so it holds for the converters built from that mapper too. One
 * that refuses an unknown field sets {@code FAIL_ON_UNKNOWN_PROPERTIES} and {@code FAIL_ON_IGNORED_PROPERTIES} on a
 * rebuilt mapper, not on a reader: reading then stops at the name of the field. With the first alone nothing is changed
 * here, or the field would be ignored. Only the names of the properties count then: a body that needs an alias
 * ({@code @JsonAlias}) has to add it. {@code UnknownFieldTest} holds both for every request body.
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
                } else if (config.isEnabled(DeserializationFeature.FAIL_ON_IGNORED_PROPERTIES)) {
                    // Every other name is one to ignore, which the second feature refuses before the value is read
                    builder.getProperties().forEachRemaining(property -> builder.addIncludable(property.getName()));
                }
                return builder;
            }
        });
    }
}
