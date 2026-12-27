package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.server.PathContainer;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import vn.sunvibe.auth.core.infrastructure.security.ratelimit.RateLimitProperties;

/**
 * The rate-limit rules against the routes the application really serves (SV-253): a route that moves while its rule
 * keeps the old path loses its limit, and {@link RateLimitRulesConfigTest}, which reads only {@code application.yml},
 * stays green. The annotations of {@code BrokerageOpenInViewTest}, so no database is needed and its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RateLimitRulesRouteTest {

	/**
	 * The routes each wildcard rule must cover. A wildcard keeps matching its other routes after one of them has moved
	 * away, so {@link #everyRule_limitsARoute} alone would not see it. A new route under a wildcard needs no line here.
	 * A path variable is written {@code {}}, whatever its name.
	 */
	private static final Map<String, Set<String>> WILDCARD_ROUTES = Map.of(
			"POST /api/v1/me/property-confirmations/**", Set.of(
					"POST /api/v1/me/property-confirmations/{}/details",
					"POST /api/v1/me/property-confirmations/{}/confirm",
					"POST /api/v1/me/property-confirmations/{}/decline",
					"POST /api/v1/me/property-confirmations/{}/check",
					"POST /api/v1/me/property-confirmations/{}/withdrawal"),
			"POST /api/v1/staff/owner-leads/*/inventory-intake/owner-confirmation", Set.of(
					"POST /api/v1/staff/owner-leads/{}/inventory-intake/owner-confirmation"),
			"POST /api/v1/me/brokerage-agreements/**", Set.of(
					"POST /api/v1/me/brokerage-agreements/confirmations",
					"POST /api/v1/me/brokerage-agreements/{}/rejection"),
			"GET /api/v1/public/listings/*", Set.of(
					"GET /api/v1/public/listings/{}"));

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	@Autowired
	private RateLimitProperties properties;

	/** Each rule is the first one that matches some route: neither its path is stale nor an earlier rule hides it. */
	@Test
	void everyRule_limitsARoute() {
		Map<String, Set<String>> routes = routesByRule();

		List<String> names = properties.rules().stream().map(RateLimitRulesRouteTest::name).toList();
		assertFalse(names.isEmpty());
		assertEquals(names.stream().distinct().toList(), names, "a second rule for one method and path never applies");
		assertEquals(List.of(), names.stream().filter(rule -> !routes.containsKey(rule)).toList(),
				"rules that limit no route");
	}

	@Test
	void everyWildcardRule_coversItsKnownRoutes() {
		Map<String, Set<String>> routes = routesByRule();

		assertEquals(new TreeSet<>(WILDCARD_ROUTES.keySet()), properties.rules().stream()
				.filter(rule -> PathPatternParser.defaultInstance.parse(rule.path()).hasPatternSyntax())
				.map(RateLimitRulesRouteTest::name).collect(Collectors.toCollection(TreeSet::new)),
				"a wildcard rule and its routes belong in WILDCARD_ROUTES");
		WILDCARD_ROUTES.forEach((rule, expected) -> {
			Set<String> covered = routes.getOrDefault(rule, Set.of());
			assertTrue(covered.containsAll(expected), rule + " covers " + covered + ", expected " + expected);
		});
	}

	/**
	 * Every route that has a limit, under the rule {@code RateLimitFilter} applies: the first that matches. A HEAD counts as
	 * a GET.
	 */
	private Map<String, Set<String>> routesByRule() {
		Map<String, Set<String>> routes = new TreeMap<>();
		for (RequestMappingInfo mapping : handlerMapping.getHandlerMethods().keySet()) {
			for (RequestMethod method : mapping.getMethodsCondition().getMethods()) {
				for (PathPattern pattern : mapping.getPathPatternsCondition().getPatterns()) {
					String path = pattern.getPatternString().replaceAll("\\{[^/]+}", "{}");
					firstRule(method.name(), path).ifPresent(rule -> routes
							.computeIfAbsent(name(rule), key -> new TreeSet<>()).add(method + " " + path));
				}
			}
		}
		return routes;
	}

	/** Asked with a sample path, as the filter sees requests and not patterns: each variable stands for one segment. */
	private Optional<RateLimitProperties.Rule> firstRule(String method, String route) {
		PathContainer path = PathContainer.parsePath(route.replace("{}", "x"));
		return properties.rules().stream()
				.filter(rule -> (rule.method().equalsIgnoreCase(method)
						|| method.equals("HEAD") && rule.method().equalsIgnoreCase("GET"))
						&& PathPatternParser.defaultInstance.parse(rule.path()).matches(path))
				.findFirst();
	}

	private static String name(RateLimitProperties.Rule rule) {
		return rule.method() + " " + rule.path();
	}
}
