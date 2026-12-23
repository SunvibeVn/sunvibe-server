package vn.sunvibe.survey;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The names of the port methods at which a test double pauses or fails (SV-253). A double compares names, so a renamed
 * method still compiles, its double never acts, and a forced order would wait 60 seconds for a pause nobody reaches. A
 * test takes its names from here into constants: a name the port does not have then stops the class before it starts a
 * context.
 */
final class PortMethods {

	private PortMethods() {
	}

	/** The name itself, once the port has a method of that name. */
	static String named(Class<?> port, String method) {
		TreeSet<String> names = Arrays.stream(port.getMethods()).map(Method::getName)
				.collect(Collectors.toCollection(TreeSet::new));
		if (!names.contains(method)) {
			throw new IllegalStateException(port.getSimpleName() + " has no method \"" + method
					+ "\": a test double acts at that name. Was it renamed? The port has " + names + ".");
		}
		return method;
	}
}
