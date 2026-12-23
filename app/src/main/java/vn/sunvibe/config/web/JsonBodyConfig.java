package vn.sunvibe.config.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Request and response bodies are JSON, as the contract declares, read and written with the application's JSON mapper; any
 * other format answers 415. Text, bytes and files keep their converters. {@link JsonBodyInterceptor} refuses a form, on
 * every path and ahead of the other interceptors. {@code RequestListLengthTest} holds the rule for every request body.
 */
@Configuration(proxyBeanMethods = false)
public class JsonBodyConfig implements WebMvcConfigurer {

    /** Stands for any body: a converter that reads it reads objects. */
    private record AnyBody(String member) {
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.configureMessageConvertersList(converters -> converters.removeIf(JsonBodyConfig::readsAnotherFormat));
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new JsonBodyInterceptor()).order(Ordered.HIGHEST_PRECEDENCE);
    }

    private static boolean readsAnotherFormat(HttpMessageConverter<?> converter) {
        return !(converter instanceof JacksonJsonHttpMessageConverter) && converter.getSupportedMediaTypes().stream()
                .filter(MediaType::isConcrete).anyMatch(type -> converter.canRead(AnyBody.class, type));
    }
}
