package vn.sunvibe.survey;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.handler.WebRequestHandlerInterceptorAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

import vn.sunvibe.survey.core.presentation.controller.checklist.SurveyChecklistController;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Every group save of a checklist runs without open-in-view, so a connection is bound for its transaction only and not
 * while its body is checked; asked of the handler mapping of the running context. The annotations of
 * {@link SurveyOpenApiTest}, so no database is needed and its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SurveyChecklistOpenInViewTest {

	private static final String CHECKLIST = "/api/v1/staff/survey-checklists/01JCHECKLIST00000000000000";

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	/** Read from the controller, so a group added later is asked for as well. */
	@Test
	void handlerChain_everyGroupSave_noOpenInView_theReadKeepsIt() throws Exception {
		List<Method> saves = Arrays.stream(SurveyChecklistController.class.getDeclaredMethods())
				.filter(method -> method.isAnnotationPresent(PutMapping.class)).toList();
		assertEquals(7, saves.size(), saves.toString());

		for (Method save : saves) {
			String path = CHECKLIST + save.getAnnotation(PutMapping.class).value()[0].replace("/{checklistId}", "");
			HandlerExecutionChain chain = chain("PUT", path);
			assertEquals(save.getName(), assertInstanceOf(HandlerMethod.class, chain.getHandler()).getMethod().getName());
			assertEquals(0, openInViewInterceptors(chain), path);
		}
		assertEquals(1, openInViewInterceptors(chain("GET", CHECKLIST)));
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
