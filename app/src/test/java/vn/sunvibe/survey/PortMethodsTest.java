package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** SV-253: a method name a port does not have is refused at once, with the port, the name and the names it has. */
class PortMethodsTest {

	private interface Inherited {
		void inherited();
	}

	private interface Port extends Inherited {
		void save(String id);
	}

	@Test
	void named_methodOfThePort_isTheName() {
		assertEquals("save", PortMethods.named(Port.class, "save"));
		assertEquals("inherited", PortMethods.named(Port.class, "inherited"));
	}

	@Test
	void named_noSuchMethod_failsWithPortNameAndChoices() {
		String message = assertThrows(IllegalStateException.class, () -> PortMethods.named(Port.class, "store"))
				.getMessage();

		assertTrue(message.startsWith("Port has no method \"store\""), message);
		assertTrue(message.endsWith("The port has [inherited, save]."), message);
	}
}
