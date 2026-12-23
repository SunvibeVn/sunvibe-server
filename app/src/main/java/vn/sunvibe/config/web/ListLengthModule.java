package vn.sunvibe.config.web;

import java.util.List;

import org.springframework.stereotype.Component;

import jakarta.validation.constraints.Size;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.TokenStreamContext;
import tools.jackson.core.util.JsonParserDelegate;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.CollectionType;

/**
 * The length of a list is checked before its elements (api-controller.md): a list with {@code @Size(max = n)} in a request
 * body is read up to its element n + 1, and the rest of it is passed over. That one element more is what the length check
 * needs to refuse the list, so a list within its limit is read whole and a longer one is refused with 400.
 * <p>
 * Boot adds the module to the application's JSON mapper, so it holds for the strict converters built from that mapper too,
 * and {@link JsonBodiesConfig} lets no other converter read a body.
 * The annotation must be one something checks: {@code @Valid} on the body, or the rules of the domain as for the survey
 * checklist. {@code RequestListLengthTest} holds that for every body.
 */
@Component
public class ListLengthModule extends SimpleModule {

    public ListLengthModule() {
        super("list-length");
        setDeserializerModifier(new ValueDeserializerModifier() {
            @Override
            public ValueDeserializer<?> modifyCollectionDeserializer(DeserializationConfig config, CollectionType type,
                    BeanDescription.Supplier bean, ValueDeserializer<?> deserializer) {
                // The size of a set is that of its distinct elements, which only the whole of it tells
                return List.class.isAssignableFrom(type.getRawClass())
                        ? new LimitedList(deserializer, type, Integer.MAX_VALUE) : deserializer;
            }
        });
    }

    /** Knows its limit once it is asked for the list of a property; without one the whole list is read. */
    private static final class LimitedList extends DelegatingDeserializer {

        private final JavaType listType;
        private final int max;

        LimitedList(ValueDeserializer<?> delegatee, JavaType listType, int max) {
            super(delegatee);
            this.listType = listType;
            this.max = max;
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> delegatee) {
            return new LimitedList(delegatee, listType, max);
        }

        @Override
        public ValueDeserializer<?> createContextual(DeserializationContext context, BeanProperty property) {
            LimitedList list = (LimitedList) super.createContextual(context, property);
            // A list inside a list is asked for with the same property, whose limit is that of the outer one
            Size size = property == null || !listType.getContentType().equals(property.getType().getContentType()) ? null
                    : property.getAnnotation(Size.class);
            return size == null ? list : new LimitedList(list.getDelegatee(), listType, size.max());
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context) {
            return super.deserialize(limited(parser), context);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context, Object into) {
            return super.deserialize(limited(parser), context, into);
        }

        private JsonParser limited(JsonParser parser) {
            return max == Integer.MAX_VALUE || !parser.isExpectedStartArrayToken() ? parser
                    : new FirstElements(parser, max + 1);
        }
    }

    /** The same JSON, the list the parser stands on ending after its first elements. */
    private static final class FirstElements extends JsonParserDelegate {

        private final TokenStreamContext list;
        private final int most;
        private int read;

        FirstElements(JsonParser parser, int most) {
            super(parser);
            this.list = parser.streamReadContext();
            this.most = most;
        }

        @Override
        public JsonToken nextToken() {
            if (delegate.streamReadContext() != list) {
                return delegate.nextToken();
            }
            if (read < most) {
                read++;
                return delegate.nextToken();
            }
            JsonToken token = delegate.nextToken();
            while (token != null && token != JsonToken.END_ARRAY) {
                delegate.skipChildren();
                token = delegate.nextToken();
            }
            return token;
        }
    }
}
