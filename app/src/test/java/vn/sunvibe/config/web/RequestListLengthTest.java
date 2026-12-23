package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Size;

/**
 * The length of a list is checked before its elements, for every request body of the API (api-controller.md): each list
 * states its maximum, the converters of Spring MVC read no more than one element above it, and a check refuses the list.
 * The bodies come from the controllers, so a new one is held to this without an entry here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RequestListLengthTest {

	/** No brief or rule states a maximum, and the route is closed (application.yml, app.property.direct-create). */
	private static final List<String> WITHOUT_A_STATED_MAXIMUM = List.of("PropertyCreateRequest.amenityTypes",
			"PropertyCreateRequest.images", "PropertyCreateRequest.ruleCategories");

	/** Refused by the rules of the domain, not by {@code @Valid}: {@code ChecklistListLimitsTest} holds each of them. */
	private static final List<String> REFUSED_BY_THE_DOMAIN = List.of("ChecklistDecisionRequest.rejectedEvidence",
			"ChecklistSaveAmenitiesRequest.content.otherItems", "ChecklistSaveAmenitiesRequest.content.sharedItems",
			"ChecklistSaveAmenitiesRequest.content.spaces", "ChecklistSaveAmenitiesRequest.content.spaces.items",
			"ChecklistSaveConditionRequest.content.spaces", "ChecklistSaveDimensionsRequest.content.spaces",
			"ChecklistSaveIdentificationRequest.content.spaces", "ChecklistSavePartsRequest.content.spaces",
			"ChecklistSaveSafetyRequest.content.hazards.value", "ChecklistSaveTermsRequest.content.common.otherFees.value",
			"ChecklistSaveTermsRequest.content.spaces", "ChecklistSaveTermsRequest.content.spaces.spaceFees.value");

	@Autowired
	private RequestMappingHandlerMapping requestMappingHandlerMapping;

	@Autowired
	private RequestMappingHandlerAdapter adapter;

	@Autowired
	private Validator validator;

	@Test
	void everyList_statesItsMaximum() {
		assertThat(lists().filter(list -> list.max() == null).map(BodyList::name).toList())
				.containsExactlyInAnyOrderElementsOf(WITHOUT_A_STATED_MAXIMUM);
	}

	@Test
	void listsWithoutBeanValidation_areThoseTheDomainRefuses() {
		assertThat(lists().filter(list -> list.max() != null && !list.validated()).map(BodyList::name).toList())
				.containsExactlyInAnyOrderElementsOf(REFUSED_BY_THE_DOMAIN);
	}

	/** One test per list, named by its body and path. */
	@TestFactory
	Stream<DynamicTest> list_isReadWholeUpToItsMaximum_andOneElementFurther() {
		return lists().filter(list -> list.max() != null).map(list -> DynamicTest.dynamicTest(list.name(), () -> {
			assertThat(sizeOf(list, read(list, list.max()))).isEqualTo(list.max());

			Object over = read(list, list.max() + 500);
			assertThat(sizeOf(list, over)).isEqualTo(list.max() + 1);
			if (list.validated()) {
				assertThat(validator.validate(over).stream()
						.filter(violation -> violation.getConstraintDescriptor().getAnnotation() instanceof Size)
						.map(violation -> violation.getPropertyPath().toString()).toList())
						.contains(String.join(".", list.path()));
			}
		}));
	}

	// ==================== the bodies of the controllers ====================

	/** @param max null when the list states none */
	private record BodyList(Class<?> body, List<String> path, Integer max, boolean validated) {

		String name() {
			return body.getSimpleName() + "." + String.join(".", path);
		}
	}

	private Stream<BodyList> lists() {
		Map<String, BodyList> found = new TreeMap<>();
		for (HandlerMethod handler : requestMappingHandlerMapping.getHandlerMethods().values()) {
			for (MethodParameter parameter : handler.getMethodParameters()) {
				if (parameter.hasParameterAnnotation(RequestBody.class)) {
					List<BodyList> lists = new ArrayList<>();
					collect(parameter.getParameterType(), parameter.getParameterType(), List.of(),
							parameter.hasParameterAnnotation(Valid.class), lists);
					lists.forEach(list -> found.put(list.name(), list));
				}
			}
		}
		assertThat(found).isNotEmpty();
		return found.values().stream();
	}

	private static void collect(Class<?> body, Class<?> type, List<String> path, boolean validated,
			List<BodyList> lists) {
		if (!type.isRecord()) {
			return;
		}
		for (RecordComponent component : type.getRecordComponents()) {
			List<String> at = Stream.concat(path.stream(), Stream.of(component.getName())).toList();
			Class<?> raw = component.getType();
			assertThat(raw.isArray() || Map.class.isAssignableFrom(raw))
					.as(body.getSimpleName() + "." + String.join(".", at) + " is a list or an object").isFalse();
			if (Collection.class.isAssignableFrom(raw)) {
				Size size = annotation(component, Size.class);
				lists.add(new BodyList(body, at, size == null || size.max() == Integer.MAX_VALUE ? null : size.max(),
						validated));
				collect(body, elementType(component), at, validated, lists);
			} else {
				collect(body, raw, at, validated, lists);
			}
		}
	}

	private static <A extends Annotation> A annotation(RecordComponent component, Class<A> type) {
		Method accessor = component.getAccessor();
		return accessor.getAnnotation(type);
	}

	private static Class<?> elementType(RecordComponent component) {
		Type element = ((ParameterizedType) component.getGenericType()).getActualTypeArguments()[0];
		return element instanceof ParameterizedType parameterized ? (Class<?>) parameterized.getRawType()
				: (Class<?>) element;
	}

	// ==================== one body, read as Spring MVC reads it ====================

	private Object read(BodyList list, int elements) throws Exception {
		String json = object(list.body(), list.path(), elements);
		MockHttpInputMessage message = new MockHttpInputMessage(
				new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
		message.getHeaders().setContentType(MediaType.APPLICATION_JSON);
		for (HttpMessageConverter<?> converter : adapter.getMessageConverters()) {
			if (converter.canRead(list.body(), MediaType.APPLICATION_JSON)) {
				return readWith(converter, list.body(), message);
			}
		}
		throw new AssertionError("No converter reads " + list.body());
	}

	@SuppressWarnings("unchecked")
	private static Object readWith(HttpMessageConverter<?> converter, Class<?> body, MockHttpInputMessage message)
			throws Exception {
		return ((HttpMessageConverter<Object>) converter).read((Class<Object>) body, message);
	}

	/** Every member is null but those on the path; the last of them is a list of that many elements. */
	private static String object(Class<?> type, List<String> path, int elements) {
		return Stream.of(type.getRecordComponents()).map(component -> {
			String value;
			if (path.isEmpty() || !component.getName().equals(path.getFirst())) {
				value = component.getType() == boolean.class ? "false" : component.getType().isPrimitive() ? "0" : "null";
			} else if (!Collection.class.isAssignableFrom(component.getType())) {
				value = object(component.getType(), path.subList(1, path.size()), elements);
			} else if (path.size() == 1) {
				value = "[" + String.join(",", java.util.Collections.nCopies(elements, element(elementType(component)))) + "]";
			} else {
				value = "[" + object(elementType(component), path.subList(1, path.size()), elements) + "]";
			}
			return "\"" + component.getName() + "\":" + value;
		}).collect(Collectors.joining(",", "{", "}"));
	}

	private static String element(Class<?> type) {
		if (type.isRecord()) {
			return object(type, List.of(), 0);
		}
		return type == String.class ? "\"x\"" : Number.class.isAssignableFrom(type) ? "1" : "null";
	}

	private static int sizeOf(BodyList list, Object body) throws ReflectiveOperationException {
		Object value = body;
		for (String name : list.path()) {
			Object owner = value instanceof List<?> outer ? outer.getFirst() : value;
			Method accessor = owner.getClass().getMethod(name);
			accessor.setAccessible(true);
			value = accessor.invoke(owner);
		}
		return ((Collection<?>) value).size();
	}
}
