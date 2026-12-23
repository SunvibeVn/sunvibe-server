package vn.sunvibe.config.web;

import java.util.List;
import java.util.stream.Stream;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.servlet.config.annotation.ContentNegotiationConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpServletRequest;

/**
 * An error keeps its answer whatever the {@code Accept} header says: JSON, as the filters and the container's error page
 * answer. The header chooses among the forms of an operation's own answer. Once an exception is being answered, any form
 * comes last on the caller's list, so the handler of every module can write its body.
 */
@Configuration(proxyBeanMethods = false)
public class ErrorAnswerFormatConfig implements WebMvcConfigurer {

    private static final String ANSWERING_AN_ERROR = ErrorAnswerFormatConfig.class.getName() + ".error";

    /** From here on this request is answered with an error. */
    public static void answerAnError(HttpServletRequest request) {
        request.setAttribute(ANSWERING_AN_ERROR, true);
    }

    @Override
    public void configureContentNegotiation(ContentNegotiationConfigurer configurer) {
        // Not a bean of its own: Spring Security would take one for itself
        configurer.strategies(List.of(new AcceptHeader()));
    }

    /** The header alone, as Spring reads it by default. */
    private static final class AcceptHeader extends HeaderContentNegotiationStrategy {

        @Override
        public List<MediaType> resolveMediaTypes(NativeWebRequest request) throws HttpMediaTypeNotAcceptableException {
            if (request.getAttribute(ANSWERING_AN_ERROR, RequestAttributes.SCOPE_REQUEST) == null) {
                return super.resolveMediaTypes(request);
            }
            try {
                return Stream.concat(super.resolveMediaTypes(request).stream(), MEDIA_TYPE_ALL_LIST.stream()).toList();
            } catch (HttpMediaTypeNotAcceptableException unreadableHeader) {
                return MEDIA_TYPE_ALL_LIST;
            }
        }
    }
}
