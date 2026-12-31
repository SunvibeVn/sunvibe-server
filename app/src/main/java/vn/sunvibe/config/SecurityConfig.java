package vn.sunvibe.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.DefaultAuthorizationManagerFactory;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.logging.LogText;
import vn.sunvibe.shared.web.MediaContentPaths;
import vn.sunvibe.auth.core.infrastructure.security.filter.JWTRequestFilter;

/**
 * Centralized Security Configuration for the entire application.
 * <p>
 * This configuration is placed in the app module (root module) to ensure
 * there is only one SecurityFilterChain for the entire modular monolith.
 * <p>
 * Security components (JWT filter, handlers) are provided by auth-service module.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
@Slf4j
public class SecurityConfig {

    private final AuthenticationConfiguration authConfiguration;
    private final JWTRequestFilter jwtRequestFilter;

    // ── Public Endpoints ────────────────────────────────────────────
    private static final String[] PUBLIC_POST_ENDPOINTS = {
            // Owner intake form (acquisition-owner-intake): an owner without an account asks to be called back;
            // rate-limited per client IP
            "/api/v1/public/owner-intake-requests",
            // The anonymous report of a listing (listing-detail BR-11; ADR-012 decision 4): a visitor without an
            // account reports a listing; a token changes nothing; rate-limited per client IP
            "/api/v1/public/listing-reports",
    };

    /**
     * The browser-session auth endpoints (auth-browser-session spec §3.1 rows 1-9): actions for visitors without a
     * session, so none takes an access token. Listed one by one, POST only; anything else under
     * {@code /api/v1/auth/**} still requires authentication. Refresh and logout identify the session by the refresh
     * cookie and check the Origin themselves.
     */
    private static final String[] PUBLIC_V1_AUTH_POST_ENDPOINTS = {
            "/api/v1/auth/login",
            "/api/v1/auth/session/refresh",
            "/api/v1/auth/session/logout",
            "/api/v1/auth/registration/phone/send-code",
            "/api/v1/auth/registration/phone/verify-code",
            "/api/v1/auth/registration",
            "/api/v1/auth/registration/email/send-code",
            "/api/v1/auth/registration/email/verify-code",
            "/api/v1/auth/registration/email",
            "/api/v1/auth/password-reset/email",
            "/api/v1/auth/password-reset/sms",
            "/api/v1/auth/password-reset/complete",
    };

    private static final String[] PUBLIC_GET_ENDPOINTS = {
            "/actuator/health",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            // Administrative-area catalog for the owner intake form (acquisition-owner-intake): public data, no login
            "/api/v1/public/provinces",
            "/api/v1/public/provinces/*/wards",
            // The anonymous listing reads (ADR-012 decision 4): the list of shown listings, by its exact path
            // (listing-search E07-S13 spec E07S13-D11), the sitemap feed, by its exact path (listing-detail E07-S4 spec
            // 5.2), and one listing by its public code (listing-publish E06-S7 spec E06S7-D8). A token, valid or not,
            // changes nothing; ListingPublicReadFilter holds the three paths' switch, the code's form and the 405 answer
            // to HEAD, and each path has its own rate rule
            "/api/v1/public/listings",
            "/api/v1/public/listings/sitemap-entries",
            "/api/v1/public/listings/*"
    };

    private static final String ADMIN_FEATURE_PATH = "/features/admin/**";
    /** The fixed messages of the chain's 401 and 403 (survey-media plan PD-2). */
    static final String UNAUTHORIZED_MESSAGE = "Authentication is required.";
    static final String FORBIDDEN_MESSAGE = "You do not have permission to access this resource.";
    private static final String CHECKLIST_REQUALIFICATION_PATH = "/api/v1/staff/survey-checklists/*/requalification";
    private static final String LANDLORD_EVIDENCE_PATH = "/api/v1/staff/owner-leads/*/inventory-intake/landlord-evidence";
    private static final String LANDLORD_WITHDRAWALS_PATH = "/api/v1/staff/owner-leads/*/inventory-intake/landlord-withdrawals";
    private static final String LANDLORD_PATH = "/api/v1/staff/owner-leads/*/inventory-intake/landlord";
    private static final String PAPER_CHECK_PATH = "/api/v1/staff/owner-leads/*/inventory-intake/paper-check";
    private static final String CASE_OWNER_ANSWERS_PATH = "/api/v1/staff/inventory-cases/*/owner-answers";

    // ── Beans ────────────────────────────────────────────────

    /**
     * SUPER_ADMIN passes every ADMIN rule (auth-roles BR-4). The one hierarchy for both the HTTP rules
     * below (picked up from the context by authorizeHttpRequests) and method security ({@code @PreAuthorize}).
     * Static, like every bean that method security needs early.
     */
    @Bean
    static RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.withDefaultRolePrefix()
                .role(RoleName.SUPER_ADMIN.name()).implies(RoleName.ADMIN.name())
                .build();
    }

    /** Makes {@code @PreAuthorize("hasRole(...)")} use {@link #roleHierarchy()}. */
    @Bean
    static MethodSecurityExpressionHandler methodSecurityExpressionHandler(RoleHierarchy roleHierarchy) {
        DefaultAuthorizationManagerFactory<MethodInvocation> authorizationManagerFactory =
                new DefaultAuthorizationManagerFactory<>();
        authorizationManagerFactory.setRoleHierarchy(roleHierarchy);
        DefaultMethodSecurityExpressionHandler expressionHandler = new DefaultMethodSecurityExpressionHandler();
        expressionHandler.setAuthorizationManagerFactory(authorizationManagerFactory);
        return expressionHandler;
    }

    @Bean
    public AuthenticationManager authenticationManager() throws Exception {
        return authConfiguration.getAuthenticationManager();
    }

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    /**
     * The chain's 401 (survey-media spec A-13, plan PD-2; SV-030): the ADR-010 envelope with code UNAUTHORIZED and a
     * fixed message, written through the JSON mapper; never the request path or the exception message. The media
     * content paths also close the connection, so an unread upload body is not drained.
     */
    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint(JsonMapper jsonMapper) {
        return (request, response, authException) -> {
            log.warn("Unauthorized request to {}", LogText.of(request.getRequestURI()));
            writeSecurityError(jsonMapper, request, response, HttpServletResponse.SC_UNAUTHORIZED,
                    ErrorCode.UNAUTHORIZED, UNAUTHORIZED_MESSAGE);
        };
    }

    /** The chain's 403, on the same envelope with code FORBIDDEN (survey-media spec A-13, plan PD-2). */
    @Bean
    public AccessDeniedHandler accessDeniedHandler(JsonMapper jsonMapper) {
        return (request, response, accessDeniedException) -> {
            log.warn("Access denied to {}", LogText.of(request.getRequestURI()));
            writeSecurityError(jsonMapper, request, response, HttpServletResponse.SC_FORBIDDEN, ErrorCode.FORBIDDEN,
                    FORBIDDEN_MESSAGE);
        };
    }

    static void writeSecurityError(JsonMapper jsonMapper, HttpServletRequest request, HttpServletResponse response,
            int status, String code, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        if (MediaContentPaths.isContentPath(request.getRequestURI())) {
            response.setHeader(HttpHeaders.CONNECTION, "close");
        }
        jsonMapper.writeValue(response.getOutputStream(), ErrorResponse.of(code, message, List.of()));
    }

    /**
     * CORS runs first in the chain with the {@code app.cors.allowed-origins} allow-list (CorsConfig), so preflights
     * are answered before authentication, a not allowed {@code Origin} is refused with 403 before any controller runs,
     * and the chain's 401/403 and every error body carry the CORS headers for an allowed origin (without them the
     * browser reports a 401 as a network error and the web app never refreshes; auth-browser-session spec §3.7).
     * The source is named explicitly: Spring MVC publishes another {@code CorsConfigurationSource} bean.
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            @Qualifier("corsConfigurationSource") CorsConfigurationSource corsConfigurationSource,
            AuthenticationEntryPoint authenticationEntryPoint, AccessDeniedHandler accessDeniedHandler)
            throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))

                .csrf(AbstractHttpConfigurer::disable)

                .authorizeHttpRequests(auth -> auth
                        // ADR-010 (SV-069): the container's error dispatch renders an error of a request this chain
                        // already decided; refused here it would answer a valid token with 401
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, PUBLIC_POST_ENDPOINTS).permitAll()
                        .requestMatchers(HttpMethod.POST, PUBLIC_V1_AUTH_POST_ENDPOINTS).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET_ENDPOINTS).permitAll()
                        .requestMatchers(HttpMethod.POST, ADMIN_FEATURE_PATH).hasRole(RoleName.ADMIN.name())
                        // property-create requalification spec 5.3: the role before the body, so a refused caller gets
                        // 403 for a body that cannot be read too; a controller annotation runs after the body is read
                        .requestMatchers(HttpMethod.POST, CHECKLIST_REQUALIFICATION_PATH)
                        .hasAnyRole(RoleName.SALE_LEADER.name(), RoleName.SALES_MANAGER.name(), RoleName.ADMIN.name())
                        // property-create paper-owner spec 7: the same for a body with a landlord's name and phone
                        .requestMatchers(HttpMethod.PUT, LANDLORD_EVIDENCE_PATH)
                        .hasAnyRole(RoleName.SALE.name(), RoleName.SALE_LEADER.name(), RoleName.SALES_MANAGER.name(),
                                RoleName.ADMIN.name())
                        // The same for what a landlord withdraws
                        .requestMatchers(HttpMethod.POST, LANDLORD_WITHDRAWALS_PATH)
                        .hasAnyRole(RoleName.SALE.name(), RoleName.SALE_LEADER.name(), RoleName.SALES_MANAGER.name(),
                                RoleName.ADMIN.name())
                        // The same for what a checker says about a landlord and for what a manager corrects; only these two
                        // roles do either (its spec 5.1)
                        .requestMatchers(HttpMethod.POST, PAPER_CHECK_PATH, PAPER_CHECK_PATH + "/refusal",
                                PAPER_CHECK_PATH + "/cancellation", PAPER_CHECK_PATH + "/old-confirmations",
                                CASE_OWNER_ANSWERS_PATH,
                                LANDLORD_EVIDENCE_PATH + "/corrections", LANDLORD_PATH + "/phone-release",
                                LANDLORD_PATH + "/lead-phone-restoration", LANDLORD_PATH + "/contact-check")
                        .hasAnyRole(RoleName.SALES_MANAGER.name(), RoleName.ADMIN.name())
                        .requestMatchers(HttpMethod.PUT, LANDLORD_PATH + "/contact")
                        .hasAnyRole(RoleName.SALES_MANAGER.name(), RoleName.ADMIN.name())
                        // The signed-in user's own account: every /api/v1/me operation needs a valid access token.
                        .requestMatchers("/api/v1/me/**").authenticated()
                        .anyRequest().authenticated()
                )

                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )

                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )

                .addFilterBefore(jwtRequestFilter, UsernamePasswordAuthenticationFilter.class)

                // Logout is a regular endpoint (AuthV1SessionController) that revokes the session's refresh tokens
                .logout(AbstractHttpConfigurer::disable);

        return http.build();
    }
}
