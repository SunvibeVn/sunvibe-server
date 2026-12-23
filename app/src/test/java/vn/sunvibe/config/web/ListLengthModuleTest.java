package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.validation.constraints.Size;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** What {@link ListLengthModule} reads of a list, on shapes no request body has yet and on JSON that is not well formed. */
class ListLengthModuleTest {

	private final JsonMapper mapper = JsonMapper.builder().addModule(new ListLengthModule()).build();

	record Limited(@Size(max = 2) List<Integer> numbers, String after) {
	}

	record Unlimited(List<Integer> numbers, @Size(min = 1) List<Integer> atLeastOne) {
	}

	record Nested(@Size(max = 2) List<List<Integer>> rows) {
	}

	record Distinct(@Size(max = 2) Set<String> names) {
	}

	@ParameterizedTest
	@ValueSource(strings = { "[1,2]", "[1,2,3]" })
	void list_upToOneElementAboveItsMaximum_isReadWhole(String numbers) {
		Limited read = mapper.readValue("{\"numbers\":" + numbers + ",\"after\":\"x\"}", Limited.class);

		assertThat(read.numbers()).hasToString(numbers.replace(",", ", "));
		assertThat(read.after()).isEqualTo("x");
	}

	@Test
	void longerList_endsAfterThatElement_andTheNextMemberIsRead() {
		Limited read = mapper.readValue("{\"numbers\":[1,2,3,4,[5,{\"a\":[]}],{\"b\":1}],\"after\":\"x\"}", Limited.class);

		assertThat(read).isEqualTo(new Limited(List.of(1, 2, 3), "x"));
	}

	@Test
	void listWithoutAMaximum_isReadWhole() {
		Unlimited read = mapper.readValue("{\"numbers\":[1,2,3,4],\"atLeastOne\":[1,2,3,4]}", Unlimited.class);

		assertThat(read.numbers()).hasSize(4);
		assertThat(read.atLeastOne()).hasSize(4);
	}

	/** The maximum is that of the outer list. */
	@Test
	void listInsideAList_isReadWhole() {
		Nested read = mapper.readValue("{\"rows\":[[1,2,3,4,5],[],[1],[2]]}", Nested.class);

		assertThat(read.rows()).containsExactly(List.of(1, 2, 3, 4, 5), List.of(), List.of(1));
	}

	/** Its size is that of its distinct elements, which only the whole of it tells. */
	@Test
	void set_isReadWhole() {
		assertThat(mapper.readValue("{\"names\":[\"a\",\"a\",\"a\",\"b\"]}", Distinct.class).names())
				.containsExactlyInAnyOrder("a", "b");
	}

	@ParameterizedTest
	@ValueSource(strings = { "{\"numbers\":[1,2,3,4,oops],\"after\":\"x\"}", "{\"numbers\":[1,2,3,4,{]}", "{\"numbers\":[1,2,3,4" })
	void malformedJsonAfterThatElement_isRefused(String json) {
		assertThatThrownBy(() -> mapper.readValue(json, Limited.class)).isInstanceOf(JacksonException.class);
	}
}
