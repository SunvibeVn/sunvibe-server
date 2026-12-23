package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Size;

/**
 * The length of a list is checked before its elements, for every request body of the API (api-controller.md): each list
 * states its maximum, the converters of Spring MVC read no more than one element above it, and a check refuses the list.
 * Bodies are JSON, the one format those converters are built for. The bodies come from the controllers, so a new one is
 * held to this without an entry here; a shape this test does not know turns it red.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RequestListLengthTest {

	/**
	 * Refused by the survey module itself, not by {@code @Valid}: {@code ChecklistListLimitsTest} holds each list of a
	 * group, {@code SurveyChecklistReviewDecideTest} the marks of a decision.
	 */
	private static final List<String> REFUSED_BY_THE_DOMAIN = List.of("ChecklistDecisionRequest.rejectedEvidence",
			"ChecklistSaveAmenitiesRequest.content.otherItems", "ChecklistSaveAmenitiesRequest.content.sharedItems",
			"ChecklistSaveAmenitiesRequest.content.spaces", "ChecklistSaveAmenitiesRequest.content.spaces.items",
			"ChecklistSaveConditionRequest.content.spaces", "ChecklistSaveDimensionsRequest.content.spaces",
			"ChecklistSaveIdentificationRequest.content.spaces", "ChecklistSavePartsRequest.content.spaces",
			"ChecklistSaveSafetyRequest.content.hazards.value", "ChecklistSaveTermsRequest.content.common.otherFees.value",
			"ChecklistSaveTermsRequest.content.spaces", "ChecklistSaveTermsRequest.content.spaces.spaceFees.value");

	private static final Set<Class<?>> SCALARS = Set.of(String.class, Boolean.class, Integer.class, Long.class,
			Double.class, BigDecimal.class);

	@Autowired
	private RequestMappingHandlerMapping requestMappingHandlerMapping;

	@Autowired
	private RequestMappingHandlerAdapter adapter;

	@Autowired
	private Validator validator;

	@Test
	void everyList_statesItsMaximum() {
		assertThat(lists().filter(list -> list.max() == null).map(BodyList::name).toList()).isEmpty();
	}

	@Test
	void listsWithoutBeanValidation_areThoseTheDomainRefuses() {
		assertThat(lists().filter(list -> list.max() != null && !list.validated()).map(BodyList::name).toList())
				.containsExactlyInAnyOrderElementsOf(REFUSED_BY_THE_DOMAIN);
	}

	/** A request body is JSON, read with the application's JSON mapper. */
	@Test
	void everyBody_isReadAsJsonOnly() {
		Set<String> others = new TreeSet<>();
		for (MethodParameter parameter : bodies()) {
			Class<?> body = parameter.getParameterType();
			for (HttpMessageConverter<?> converter : adapter.getMessageConverters()) {
				for (MediaType type : converter.getSupportedMediaTypes(body)) {
					// A converter for a wildcard is asked for a type nobody defined, with the suffix if it names one
					String subtype = type.getSubtype();
					MediaType concrete = type.isConcrete() ? type : MediaType.valueOf("application/x-any"
							+ (subtype.startsWith("*+") ? subtype.substring(1) : ""));
					if (converter.canRead(body, concrete) && !isJson(concrete)) {
						others.add(converter.getClass().getSimpleName() + " reads " + concrete);
					}
				}
			}
		}
		assertThat(others).isEmpty();
	}

	private static boolean isJson(MediaType type) {
		return type.getSubtype().equals("json") || type.getSubtype().endsWith("+json");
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
						.map(violation -> violation.getPropertyPath().toString().replaceAll("\\[\\d*]", "")).toList())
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
		for (MethodParameter parameter : bodies()) {
			List<BodyList> lists = new ArrayList<>();
			collect(parameter.getParameterType(), parameter.getGenericParameterType(), List.of(),
					parameter.hasParameterAnnotation(Valid.class), lists);
			lists.forEach(list -> found.put(list.name(), list));
		}
		assertThat(found).isNotEmpty();
		return found.values().stream();
	}

	private List<MethodParameter> bodies() {
		List<MethodParameter> bodies = new ArrayList<>();
		for (HandlerMethod handler : requestMappingHandlerMapping.getHandlerMethods().values()) {
			for (MethodParameter parameter : handler.getMethodParameters()) {
				assertThat(HttpEntity.class.isAssignableFrom(parameter.getParameterType())
						|| parameter.hasParameterAnnotation(RequestPart.class))
						.as(handler + " takes its body as a @RequestBody").isFalse();
				if (parameter.hasParameterAnnotation(RequestBody.class)) {
					bodies.add(parameter);
				}
			}
		}
		assertThat(bodies).isNotEmpty();
		return bodies;
	}

	/** Every member down to the scalars; a type outside the shapes named here is refused, not passed over. */
	private static void collect(Class<?> body, Type type, List<String> path, boolean validated, List<BodyList> lists) {
		Class<?> raw = raw(type);
		String name = body.getSimpleName() + "." + String.join(".", path);
		assertThat(raw.isArray() || raw.isInterface()).as(name + " (" + type + ") is a class").isFalse();
		if (raw == Optional.class) {
			collect(body, argument(type), path, validated, lists);
		} else if (raw.isRecord()) {
			for (RecordComponent component : raw.getRecordComponents()) {
				List<String> at = Stream.concat(path.stream(), Stream.of(component.getName())).toList();
				if (component.getType() == List.class) {
					Size size = component.getAccessor().getAnnotation(Size.class);
					lists.add(new BodyList(body, at,
							size == null || size.max() == Integer.MAX_VALUE ? null : size.max(), validated));
					collect(body, argument(component.getGenericType()), at, validated, lists);
				} else {
					collect(body, component.getGenericType(), at, validated, lists);
				}
			}
		} else if (path.isEmpty() && raw.getPackageName().startsWith("vn.sunvibe.")) {
			// A body that is an ordinary class: its fields, none of them a list and none inherited
			assertThat(raw.isEnum() || raw.getSuperclass() == Object.class).as(name + " inherits no field").isTrue();
			for (Field field : raw.getDeclaredFields()) {
				if (!Modifier.isStatic(field.getModifiers())) {
					collect(body, field.getGenericType(), List.of(field.getName()), validated, lists);
				}
			}
		} else {
			assertThat(raw.isPrimitive() || raw.isEnum() || SCALARS.contains(raw)
					|| raw.getPackageName().equals("java.time"))
					.as(name + " (" + type + ") is a scalar, a record or a List of them").isTrue();
		}
	}

	private static Class<?> raw(Type type) {
		return type instanceof ParameterizedType parameterized ? (Class<?>) parameterized.getRawType()
				: (Class<?>) type;
	}

	private static Type argument(Type type) {
		return ((ParameterizedType) type).getActualTypeArguments()[0];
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
			Type member = component.getType() == Optional.class ? argument(component.getGenericType())
					: component.getGenericType();
			String value;
			if (path.isEmpty() || !component.getName().equals(path.getFirst())) {
				value = member == boolean.class ? "false" : component.getType().isPrimitive() ? "0" : "null";
			} else if (raw(member) != List.class) {
				value = object(raw(member), path.subList(1, path.size()), elements);
			} else if (path.size() == 1) {
				value = "[" + String.join(",", Collections.nCopies(elements, element(raw(argument(member))))) + "]";
			} else {
				value = "[" + object(raw(argument(member)), path.subList(1, path.size()), elements) + "]";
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
			value = accessor.invoke(owner) instanceof Optional<?> optional ? optional.orElseThrow() : accessor.invoke(owner);
		}
		return ((List<?>) value).size();
	}
}
