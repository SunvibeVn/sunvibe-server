package vn.sunvibe.survey.core.presentation.filter;

import java.io.IOException;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import vn.sunvibe.survey.core.application.shared.common.SecurityEventRecorder;

/**
 * Writes the refusal events of a survey request after the request has been handled (SV-052). Open-in-view keeps the
 * request's database connection until the dispatcher returns, so a write before that would ask the pool for a second
 * connection: a burst of refused requests could then empty the pool and lose its own rows. It runs on every path and
 * does nothing when no refusal was deferred, so a new survey endpoint cannot be forgotten.
 */
@Component
public class SurveySecurityEventFilter extends OncePerRequestFilter {

    private final SecurityEventRecorder securityEvents;

    public SurveySecurityEventFilter(SecurityEventRecorder securityEvents) {
        this.securityEvents = securityEvents;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        securityEvents.beginRequest();
        try {
            filterChain.doFilter(request, response);
        } finally {
            securityEvents.endRequest();
        }
    }
}
