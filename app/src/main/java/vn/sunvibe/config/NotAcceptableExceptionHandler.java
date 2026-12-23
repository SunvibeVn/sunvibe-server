package vn.sunvibe.config;

import java.io.IOException;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.log4j.Log4j2;
import vn.sunvibe.config.web.ErrorAnswerFormatConfig;

/**
 * The first to see an exception of an operation, whichever module it is for. A request that accepts no form of the
 * operation's answer gets 406 here; its {@code Accept} header may be quoted in the message, so a log line names the class
 * only. Every other exception goes on to the handler of its module, which answers in JSON whatever the header says
 * ({@link ErrorAnswerFormatConfig}).
 *
 * <p>Runs before every {@code @RestControllerAdvice}, like {@link UnreadableRequestExceptionHandler}, so a new module
 * needs no entry of its own. {@link ContainerErrorController} writes the 406 in the shared envelope.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@Log4j2
public class NotAcceptableExceptionHandler implements HandlerExceptionResolver {

    /** @return an empty view when the request is answered here, null for any other exception */
    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception e) {
        ErrorAnswerFormatConfig.answerAnError(request);
        if (!(e instanceof HttpMediaTypeNotAcceptableException notAcceptable)) {
            return null;
        }
        log.warn("Request refused by the framework: {} ({})", e.getClass().getSimpleName(),
                HttpStatus.NOT_ACCEPTABLE.value());
        try {
            // The forms the operation has, in the Accept header of the answer
            notAcceptable.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
            response.sendError(HttpStatus.NOT_ACCEPTABLE.value());
        } catch (IOException | IllegalStateException failure) {
            // The client is gone or the answer has begun: the other handlers must not log the exception instead
            log.debug("The refusal could not be sent: {}", failure.getClass().getSimpleName());
        }
        return new ModelAndView();
    }
}
