package vn.sunvibe.config.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.annotation.ResponseStatusExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.HttpEntityMethodProcessor;
import org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;

/**
 * SV-103: Spring MVC logs at INFO or less in every configuration the jar carries, also when the rest of Spring's web classes log
 * at DEBUG, which is what {@code debug=true} sets. The levels of the files are put on a Logback context of the test's own,
 * so the inheritance between loggers is the real one and no other test sees them.
 */
class SpringMvcLogLevelConfigTest {

	private static final String BASE = "application.yml";
	private static final String LEVEL = "logging.level.";

	private static final List<Class<?>> SPRING_MVC = List.of(HandlerMethod.class,
			ExceptionHandlerExceptionResolver.class, ResponseStatusExceptionResolver.class,
			DefaultHandlerExceptionResolver.class, RequestResponseBodyMethodProcessor.class,
			HttpEntityMethodProcessor.class);

	/** Every file, so a profile added later is held too. */
	static Stream<String> packagedConfigurations() throws IOException {
		return Stream.of(new PathMatchingResourcePatternResolver().getResources("classpath*:application*.yml"))
				.map(Resource::getFilename);
	}

	@ParameterizedTest
	@MethodSource("packagedConfigurations")
	void springMvc_staysAtInfo_whenTheOtherWebClassesLogAtDebug(String file) throws IOException {
		LoggerContext context = new LoggerContext();
		context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.INFO);
		context.getLogger("org.springframework.web").setLevel(Level.DEBUG);

		applyLevels(context, BASE);
		applyLevels(context, file);

		for (Class<?> type : SPRING_MVC) {
			assertThat(context.getLogger(type).isDebugEnabled()).as(type.getSimpleName()).isFalse();
		}
	}

	private static void applyLevels(LoggerContext context, String file) throws IOException {
		for (PropertySource<?> source : new YamlPropertySourceLoader().load(file, new ClassPathResource(file))) {
			for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
				if (name.startsWith(LEVEL)) {
					context.getLogger(name.substring(LEVEL.length()))
							.setLevel(Level.valueOf(String.valueOf(source.getProperty(name))));
				}
			}
		}
	}
}
