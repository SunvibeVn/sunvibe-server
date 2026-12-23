package vn.sunvibe.config.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers {@link JsonBodyInterceptor} on every path, ahead of the other interceptors. */
@Configuration(proxyBeanMethods = false)
public class JsonBodyConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new JsonBodyInterceptor()).order(Ordered.HIGHEST_PRECEDENCE);
    }
}
