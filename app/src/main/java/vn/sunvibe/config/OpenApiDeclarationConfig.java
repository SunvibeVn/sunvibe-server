package vn.sunvibe.config;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.servers.Server;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;

import java.util.List;
import java.util.Map;

/**
 * What the API contract declares once for every operation (SV-249): its title and version, the server, the item of
 * {@code errors} and which operations need a sign-in. The version is that of the paths, {@code /api/v1}: it moves only
 * with them, so a build or a release leaves the contract as it was. The server is the host that serves the document: a
 * deployment has its own address, and the web app takes it from its configuration.
 */
@Configuration
@OpenAPIDefinition(info = @Info(title = "43space API", version = "v1"), servers = @Server(url = "/"))
public class OpenApiDeclarationConfig {

    private static final List<String> VISITOR_PATHS = List.of("/api/v1/public/", "/api/v1/auth/");

    /**
     * {@code ErrorResponse} is generic, so springdoc writes its {@code errors} as a list of anything. Every handler and
     * filter puts {@link ValidationError} there or nothing.
     */
    @Bean
    public OpenApiCustomizer errorItemCustomizer() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
                return;
            }
            @SuppressWarnings("rawtypes")
            Map<String, Schema> schemas = openApi.getComponents().getSchemas();
            Schema<?> errorResponse = schemas.get(ErrorResponse.class.getSimpleName());
            if (errorResponse == null) {
                return;
            }
            schemas.putAll(ModelConverters.getInstance(true).readAll(ValidationError.class));
            Schema<?> errors = (Schema<?>) errorResponse.getProperties().get("errors");
            errors.setItems(new Schema<>().$ref(ValidationError.class.getSimpleName()));
        };
    }

    /**
     * Every operation needs a sign-in and declares {@code bearerAuth}, except under the two prefixes for visitors, where an
     * operation declares only what it says itself, such as the refresh cookie. {@code SecurityConfig} decides who gets in;
     * {@code OpenApiDeclarationsTest} asks its running chain about every operation and fails when the two disagree.
     */
    @Bean
    public OpenApiCustomizer signInCustomizer() {
        return openApi -> openApi.getPaths().forEach((path, item) -> item.readOperations().forEach(operation -> {
            if (VISITOR_PATHS.stream().noneMatch(path::startsWith) && operation.getSecurity() == null) {
                operation.addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
            }
        }));
    }
}
