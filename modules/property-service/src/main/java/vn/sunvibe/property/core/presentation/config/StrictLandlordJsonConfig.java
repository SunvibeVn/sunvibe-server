package vn.sunvibe.property.core.presentation.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordEvidenceRequest;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * Strict bodies of the landlord commands (property-create paper-owner spec 7, BR-22), as survey-service reads its checklists:
 * the request records of {@code ..presentation.dto.request.landlord} are read with the application's JSON mapper, but a field
 * they do not declare, such as an identity number or a file, is a 400 at its name and its value is not read; so are a null for
 * a primitive, a fraction for a whole number and a date with a time. The converter only reads those records and never writes;
 * it is not a bean, so every other body of the module is read as before.
 */
@Configuration
public class StrictLandlordJsonConfig implements WebMvcConfigurer {

    private static final String REQUEST_PACKAGE = LandlordEvidenceRequest.class.getPackageName();

    private final JsonMapper applicationMapper;

    public StrictLandlordJsonConfig(JsonMapper applicationMapper) {
        this.applicationMapper = applicationMapper;
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.addCustomConverter(new StrictLandlordConverter(applicationMapper.rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        DeserializationFeature.FAIL_ON_IGNORED_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .addModule(new SimpleModule("landlord-dates").addDeserializer(LocalDate.class, new DateTextDeserializer()))
                .build()));
    }

    /** A date is a text such as 2020-05-04: a time after it, a number of days or an array of parts is none. */
    private static final class DateTextDeserializer extends StdScalarDeserializer<LocalDate> {

        DateTextDeserializer() {
            super(LocalDate.class);
        }

        @Override
        public LocalDate deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                try {
                    return LocalDate.parse(parser.getString());
                } catch (DateTimeParseException e) {
                    // the answer below: the message of this exception repeats the value
                }
            }
            return context.reportInputMismatch(LocalDate.class, "Not a date");
        }
    }

    private static final class StrictLandlordConverter extends JacksonJsonHttpMessageConverter {

        StrictLandlordConverter(JsonMapper mapper) {
            super(mapper);
        }

        @Override
        public boolean canRead(ResolvableType type, MediaType mediaType) {
            return isLandlordRequest(type.toClass()) && super.canRead(type, mediaType);
        }

        @Override
        public boolean canRead(Class<?> clazz, MediaType mediaType) {
            return isLandlordRequest(clazz) && super.canRead(clazz, mediaType);
        }

        @Override
        public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
            return false;
        }

        @Override
        public boolean canWrite(Class<?> clazz, MediaType mediaType) {
            return false;
        }

        private static boolean isLandlordRequest(Class<?> type) {
            return type != null && REQUEST_PACKAGE.equals(type.getPackageName());
        }
    }
}
