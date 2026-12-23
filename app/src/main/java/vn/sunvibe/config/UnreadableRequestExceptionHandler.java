package vn.sunvibe.config;

import java.io.IOException;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.log4j.Log4j2;

/**
 * A request whose parameters cannot be read answers 400, whichever module it is for: the container and the firewall
 * read them only when an operation asks, so their refusal arrives as an exception inside Spring MVC. It is the caller's
 * mistake, and the message of either exception may quote the request, so a log line names the class only.
 *
 * <p>Runs before every {@code @RestControllerAdvice}, whose order among themselves is a tie, so a new module needs no
 * entry of its own. {@link ContainerErrorController} writes the answer: 400 MALFORMED_REQUEST in the shared envelope.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Log4j2
public class UnreadableRequestExceptionHandler implements HandlerExceptionResolver {

    /** @return an empty view when the request is answered here, null for any other exception */
    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception e) {
        if (!(e instanceof InvalidParameterException) && !(e instanceof RequestRejectedException)) {
            return null;
        }
        log.warn("Request refused, it cannot be read: {}", e.getClass().getSimpleName());
        try {
            response.sendError(HttpStatus.BAD_REQUEST.value());
        } catch (IOException | IllegalStateException failure) {
            // The client is gone or the answer has begun: the other handlers must not log the exception instead
            log.debug("The refusal could not be sent: {}", failure.getClass().getSimpleName());
        }
        return new ModelAndView();
    }
}
