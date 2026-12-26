package vn.sunvibe.survey;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.handler.WebRequestHandlerInterceptorAdapter;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * No operation of survey-service has open-in-view, so a request holds a connection for its transactions only and none
 * while its answer is written (SV-173); asked of the handler mapping of the running context. The annotations of
 * {@link SurveyOpenApiTest}, so no database is needed and its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SurveyOpenInViewTest {

	private static final String CONTROLLERS = "vn.sunvibe.survey.core.presentation.controller.";
	private static final String ID = "01JSURVEY00000000000000000";
	private static final String CHECKLIST = "/api/v1/staff/survey-checklists/" + ID;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	/** The two photo operations that answer the photo list, by name. */
	@Test
	void handlerChain_photoListAndDeselection_noOpenInView() throws Exception {
		assertEquals(0, openInViewInterceptors(chain("GET", CHECKLIST + "/media")));
		assertEquals(0, openInViewInterceptors(chain("POST", CHECKLIST + "/media/" + ID + "/deselection")));
	}

	/** Read from the mapping, so an operation added later is asked for as well. */
	@Test
	void handlerChain_everySurveyOperation_noOpenInView() throws Exception {
		Set<String> asked = new TreeSet<>();
		Set<String> keepIt = new TreeSet<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> mapped : handlerMapping.getHandlerMethods().entrySet()) {
			if (!mapped.getValue().getBeanType().getName().startsWith(CONTROLLERS)) {
				continue;
			}
			for (RequestMethod method : mapped.getKey().getMethodsCondition().getMethods()) {
				for (String pattern : mapped.getKey().getPatternValues()) {
					String operation = method + " " + pattern;
					HandlerExecutionChain chain = chain(method.name(), pattern.replace("{takeoverNo}", "1")
							.replace("{variant}", "preview").replaceAll("\\{\\w+}", ID));
					assertEquals(mapped.getValue().getMethod(), assertInstanceOf(HandlerMethod.class,
							chain.getHandler()).getMethod(), operation);
					asked.add(operation);
					if (openInViewInterceptors(chain) != 0) {
						keepIt.add(operation);
					}
				}
			}
		}
		assertTrue(asked.size() >= 34, asked.toString());
		assertEquals(Set.of(), keepIt);
	}

	/** The paths of the lead that belong to other modules, beside the four of the survey, keep it. */
	@Test
	void handlerChain_otherPathsOfTheLead_keepOpenInView() throws Exception {
		for (String path : List.of("", "/activities", "/inventory-intake")) {
			assertEquals(1, openInViewInterceptors(chain("GET", "/api/v1/staff/owner-leads/" + ID + path)), path);
		}
	}

	private HandlerExecutionChain chain(String method, String path) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setRequestURI(path);
		ServletRequestPathUtils.parseAndCache(request);
		HandlerExecutionChain chain = handlerMapping.getHandler(request);
		assertNotNull(chain, method + " " + path);
		return chain;
	}

	private static long openInViewInterceptors(HandlerExecutionChain chain) {
		return chain.getInterceptorList().stream().filter(WebRequestHandlerInterceptorAdapter.class::isInstance).count();
	}
}
