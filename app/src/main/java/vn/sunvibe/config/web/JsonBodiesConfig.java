package vn.sunvibe.config.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Request and response bodies are JSON (the contract declares no other format for them), read and written by converters
 * built from the application's JSON mapper. A converter that a library on the class path adds for another format has a
 * mapper of its own, without the settings of the application, so it is left out and its media type answers 415. Text,
 * bytes and files keep their converters. {@code RequestListLengthTest} holds this for every request body.
 */
@Configuration
public class JsonBodiesConfig implements WebMvcConfigurer {

    /** Stands for any body: a converter that reads it reads objects. */
    private record AnyBody(String member) {
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.configureMessageConvertersList(converters -> converters.removeIf(JsonBodiesConfig::readsAnotherFormat));
    }

    private static boolean readsAnotherFormat(HttpMessageConverter<?> converter) {
        return !(converter instanceof JacksonJsonHttpMessageConverter) && converter.getSupportedMediaTypes().stream()
                .filter(MediaType::isConcrete).anyMatch(type -> converter.canRead(AnyBody.class, type));
    }
}
