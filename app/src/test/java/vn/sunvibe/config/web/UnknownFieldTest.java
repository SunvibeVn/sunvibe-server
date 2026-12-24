package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import tools.jackson.core.JsonParser;
import tools.jackson.core.util.JsonParserDelegate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.exc.PropertyBindingException;
import vn.sunvibe.auth.core.presentation.dto.request.auth.LoginRequest;
import vn.sunvibe.property.core.presentation.exception.IntakeExceptionHandler;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;
import vn.sunvibe.survey.core.presentation.dto.request.checklist.ChecklistTakeoverRequest;
import vn.sunvibe.survey.core.presentation.exception.SurveyExceptionHandler;

/**
 * A field a request body does not declare: ignored, and its value passed over without being read, or refused where the
 * body is read strictly. Holds for every request body of the controllers, and each is read as Spring MVC reads it. The
 * annotations of {@link RequestListLengthTest}, so its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class UnknownFieldTest {

	private static final String UNKNOWN_NAME = "zqUnknown";
	private static final String UNKNOWN_TEXT = "zqText";
	private static final String UNKNOWN = "\"" + UNKNOWN_NAME + "\":[\"" + UNKNOWN_TEXT + "\",{\"a\":\"" + UNKNOWN_TEXT
			+ "\",\"b\":[1,1.5,true,null]}]";

	/** The landlord bodies of property-service (property-create paper-owner spec 7). */
	private static final String LANDLORD_PACKAGE = "vn.sunvibe.property.core.presentation.dto.request.landlord";

	/** The packages of the bodies that refuse such a field (survey-checklist spec A-4, survey-media spec A-11). */
	private static final List<String> STRICT_PACKAGES = List.of(
			"vn.sunvibe.survey.core.presentation.dto.request.checklist",
			"vn.sunvibe.survey.core.presentation.dto.request.media", LANDLORD_PACKAGE);

	@Autowired
	private RequestMappingHandlerMapping requestMappingHandlerMapping;

	@Autowired
	private RequestMappingHandlerAdapter adapter;

	@Autowired
	private SurveyExceptionHandler surveyExceptionHandler;

	@Autowired
	private IntakeExceptionHandler intakeExceptionHandler;

	// ==================== the answers ====================

	/** Before, between and after the fields it knows, twice, and whatever the value is. */
	@Test
	void unknownField_isIgnored() throws Exception {
		for (String value : List.of("null", "true", "\"x\"", "1", "-0.5e-3", "1e999999999", "9".repeat(1000), "{}", "[]",
				"\"\\u0000\\ud800\\n\"", "\"" + "x".repeat(200_000) + "\"", "[".repeat(400) + "]".repeat(400),
				"{\"username\":\"other\",\"password\":\"other\",\"a\":[{\"password\":1}]}")) {
			String unknown = "\"zq\":" + value;
			for (String body : List.of(
					"{" + unknown + ",\"username\":\"name\",\"password\":\"word\"}",
					"{\"username\":\"name\"," + unknown + "," + unknown + ",\"password\":\"word\"}",
					"{\"username\":\"name\",\"password\":\"word\"," + unknown + "}")) {
				assertThat(readLogin(body.getBytes(StandardCharsets.UTF_8))).as(shortened(value))
						.isEqualTo(new LoginRequest(null, "name", "word"));
			}
		}
	}

	/** Passing over a value is no reason to take what is not JSON, or what is past a limit of the JSON reader. */
	@Test
	void unreadableValueOfAnUnknownField_isRefused() {
		for (String value : List.of("", "x", "NaN", "01", "1.", "\"\\x\"", "\"\\u00g0\"", "\"a\nb\"", "\"open", "[1,]",
				"[1", "{\"a\":1]", "{a:1}", "{\"a\"}", "9".repeat(1001), "0." + "9".repeat(1001),
				"[".repeat(600) + "]".repeat(600), "{\"" + "n".repeat(60_000) + "\":1}")) {
			assertThatThrownBy(() -> readLogin(("{\"password\":\"word\",\"zq\":" + value + "}")
					.getBytes(StandardCharsets.UTF_8))).as(shortened(value))
					.isInstanceOf(HttpMessageNotReadableException.class);
		}
		// A byte that begins no character, and one that does not go on with it
		for (String bytes : List.of("\u00ff", "\u00c3(", "\u00e2\u0082(", "\u00f0\u009f(\u0080")) {
			assertThatThrownBy(() -> readLogin(("{\"password\":\"word\",\"zq\":\"" + bytes + "\"}")
					.getBytes(StandardCharsets.ISO_8859_1))).isInstanceOf(HttpMessageNotReadableException.class);
		}
	}

	/** The one text of an unknown field that is ignored though a declared field refuses it: it is passed over, not decoded. */
	@Test
	void surrogateInUtf8Bytes_isRefusedInADeclaredFieldOnly() throws Exception {
		String surrogate = "\u00ed\u00a0\u0080";

		assertThat(readLogin(("{\"username\":\"name\",\"password\":\"word\",\"zq\":\"" + surrogate + "\"}")
				.getBytes(StandardCharsets.ISO_8859_1))).isEqualTo(new LoginRequest(null, "name", "word"));
		assertThatThrownBy(() -> readLogin(("{\"password\":\"" + surrogate + "\"}").getBytes(StandardCharsets.ISO_8859_1)))
				.isInstanceOf(HttpMessageNotReadableException.class);
	}

	private Object readLogin(byte[] json) throws Exception {
		MockHttpInputMessage message = new MockHttpInputMessage(new ByteArrayInputStream(json));
		message.getHeaders().setContentType(MediaType.APPLICATION_JSON);
		return converter(LoginRequest.class).read(LoginRequest.class, message);
	}

	private static String shortened(String value) {
		return value.length() + ": " + value.substring(0, Math.min(40, value.length()));
	}

	// ==================== every request body ====================

	@Test
	void bodiesThatRefuseAnUnknownField_areTheStrictOnes() {
		assertThat(bodies()).isNotEmpty().allSatisfy((name, type) -> assertThat(isStrict(converter((Class<?>) type).getMapper()))
				.as(name).isEqualTo(STRICT_PACKAGES.contains(((Class<?>) type).getPackageName())));
	}

	/** One test per body: the field is in the body and in every object inside it. */
	@TestFactory
	Stream<DynamicTest> unknownField_inEveryObjectOfABody_isIgnoredUnreadOrRefused() {
		return bodies().values().stream().map(type -> DynamicTest.dynamicTest(type.getSimpleName(), () -> {
			JsonMapper mapper = converter(type).getMapper();
			List<String> read = new ArrayList<>();

			if (isStrict(mapper)) {
				assertThatThrownBy(() -> read(mapper, type, object(type, "," + UNKNOWN), read))
						.isInstanceOfSatisfying(PropertyBindingException.class,
								refusal -> assertThat(refusal.getPropertyName()).isEqualTo(UNKNOWN_NAME));
				assertThat(read).as("texts read from the unknown field").isEmpty();
				return;
			}
			assertThat(read(mapper, type, object(type, "," + UNKNOWN), read)).usingRecursiveComparison()
					.isEqualTo(read(mapper, type, object(type, ""), new ArrayList<>()));
			assertThat(read).as("texts read from the unknown field").isEmpty();
		}));
	}

	/** The field is in one object of the body at a time, and it is the only fault: the answer names it where it is. */
	@TestFactory
	Stream<DynamicTest> unknownField_onlyFaultOfAStrictBody_isNamedOnItsPath() {
		return bodies().values().stream().filter(type -> STRICT_PACKAGES.contains(type.getPackageName()))
				.map(type -> DynamicTest.dynamicTest(type.getSimpleName(), () -> {
					for (Place place : places(type)) {
						String field = place.path() + UNKNOWN_NAME;
						assertRefusal(type, place.json(), field, field + " is not a known field.");
					}
				}));
	}

	/** Reading stops at the field, so it is named before a fault that comes after it, or that only the end shows. */
	@Test
	void unknownFieldAndAnotherFault_strictBody_theFirstInTheBodyIsNamed() {
		for (String body : List.of("{\"holder\":1,\"expectedVersion\":\"x\"}", "{\"holder\":1}", "{\"holder\":[1,",
				"{\"holder\":1,\"other\":2,\"expectedVersion\":1}")) {
			assertRefusal(ChecklistTakeoverRequest.class, body, "holder", "holder is not a known field.");
		}
		assertRefusal(ChecklistTakeoverRequest.class, "{\"expectedVersion\":\"x\",\"holder\":1}", "expectedVersion",
				"Value is not valid for this field.");
	}

	private void assertRefusal(Class<?> type, String json, String field, String message) {
		MockHttpInputMessage body = new MockHttpInputMessage(json.getBytes(StandardCharsets.UTF_8));
		body.getHeaders().setContentType(MediaType.APPLICATION_JSON);

		assertThatThrownBy(() -> converter(type).read(type, body)).as(json)
				.isInstanceOfSatisfying(HttpMessageNotReadableException.class, refusal -> {
					ResponseEntity<ErrorResponse<ValidationError>> answer = LANDLORD_PACKAGE.equals(type.getPackageName())
							? intakeExceptionHandler.handleUnreadable(refusal)
							: surveyExceptionHandler.handleUnreadableBody(refusal);
					assertThat(answer.getStatusCode().value()).as(json).isEqualTo(400);
					assertThat(answer.getBody().code()).as(json).isEqualTo("VALIDATION_FAILED");
					assertThat(answer.getBody().errors()).as(json).singleElement().satisfies(error -> {
						assertThat(error.field()).as(json).isEqualTo(field);
						assertThat(error.message()).as(json).isEqualTo(message);
					});
				});
	}

	private Map<String, Class<?>> bodies() {
		Map<String, Class<?>> bodies = new TreeMap<>();
		for (HandlerMethod handler : requestMappingHandlerMapping.getHandlerMethods().values()) {
			for (MethodParameter parameter : handler.getMethodParameters()) {
				if (parameter.hasParameterAnnotation(RequestBody.class)) {
					bodies.put(parameter.getParameterType().getName(), parameter.getParameterType());
				}
			}
		}
		return bodies;
	}

	private JacksonJsonHttpMessageConverter converter(Class<?> body) {
		for (HttpMessageConverter<?> converter : adapter.getMessageConverters()) {
			if (converter.canRead(body, MediaType.APPLICATION_JSON)) {
				return (JacksonJsonHttpMessageConverter) converter;
			}
		}
		throw new AssertionError("No converter reads " + body);
	}

	private static boolean isStrict(JsonMapper mapper) {
		return mapper.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
	}

	private static Object read(JsonMapper mapper, Class<?> type, String json, List<String> read) {
		return mapper.readValue(new UnknownTextRecorder(mapper.createParser(json), read), type);
	}

	/** Notes each time the text of the unknown field is asked for; a value that is only passed over is not. */
	private static final class UnknownTextRecorder extends JsonParserDelegate {

		private final List<String> read;

		UnknownTextRecorder(JsonParser parser, List<String> read) {
			super(parser);
			this.read = read;
		}

		@Override
		public String getString() {
			return noted(super.getString());
		}

		@Override
		public char[] getStringCharacters() {
			noted(super.getString());
			return super.getStringCharacters();
		}

		private String noted(String text) {
			if (UNKNOWN_TEXT.equals(text)) {
				read.add(text);
			}
			return text;
		}
	}

	/** Each list holds one element, each object its own fields, and every scalar is null or zero. */
	private static String object(Type type, String more) {
		Class<?> raw = raw(type);
		if (!raw.isRecord()) {
			// An ordinary class: its fields are scalars (RequestListLengthTest)
			return more.isEmpty() ? "{}" : "{" + more.substring(1) + "}";
		}
		String fields = Stream.of(raw.getRecordComponents())
				.map(component -> "\"" + component.getName() + "\":" + value(component.getGenericType(), more))
				.collect(Collectors.joining(","));
		return "{" + (fields.isEmpty() ? more.replaceFirst("^,", "") : fields + more) + "}";
	}

	/** A body with the unknown field in one of its objects; the path leads to that object and ends with a dot, or is empty. */
	private record Place(String path, String json) {
	}

	private static List<Place> places(Type type) {
		Class<?> raw = raw(type);
		if (raw == Optional.class) {
			return places(argument(type));
		}
		if (raw == List.class) {
			return places(argument(type)).stream().map(place -> new Place("0." + place.path(), "[" + place.json() + "]"))
					.toList();
		}
		if (!raw.isRecord()) {
			return List.of();
		}
		List<String> fields = new ArrayList<>();
		for (RecordComponent component : raw.getRecordComponents()) {
			fields.add("\"" + component.getName() + "\":" + value(component.getGenericType(), ""));
		}
		List<Place> places = new ArrayList<>();
		places.add(new Place("", "{" + String.join(",", with(fields, fields.size(), UNKNOWN)) + "}"));
		for (int i = 0; i < fields.size(); i++) {
			RecordComponent component = raw.getRecordComponents()[i];
			for (Place inner : places(component.getGenericType())) {
				places.add(new Place(component.getName() + "." + inner.path(), "{" + String.join(",",
						with(fields, i, "\"" + component.getName() + "\":" + inner.json())) + "}"));
			}
		}
		return places;
	}

	private static List<String> with(List<String> fields, int index, String field) {
		List<String> changed = new ArrayList<>(fields);
		if (index < fields.size()) {
			changed.set(index, field);
		} else {
			changed.add(field);
		}
		return changed;
	}

	private static String value(Type type, String more) {
		Class<?> raw = raw(type);
		if (raw == Optional.class) {
			return value(argument(type), more);
		}
		if (raw == List.class) {
			return "[" + value(argument(type), more) + "]";
		}
		return raw.isRecord() ? object(type, more) : raw == boolean.class ? "false" : raw.isPrimitive() ? "0" : "null";
	}

	private static Class<?> raw(Type type) {
		return type instanceof ParameterizedType parameterized ? (Class<?>) parameterized.getRawType() : (Class<?>) type;
	}

	private static Type argument(Type type) {
		return ((ParameterizedType) type).getActualTypeArguments()[0];
	}
}
