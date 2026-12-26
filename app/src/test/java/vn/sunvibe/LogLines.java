package vn.sunvibe;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The captured log of a Spring Boot test, by the level each event was written at. */
public final class LogLines {

	/** The start of an event: the time, the level in its column, the process id. */
	private static final String EVENT = "\\d{4}-\\d\\d-\\d\\dT\\S+ +%s +\\d+ --- ";
	private static final Pattern NEXT_EVENT = Pattern.compile("(?m)^(?=" + EVENT.formatted("[A-Z]+") + ")");
	private static final Pattern WARNING_OR_ERROR = Pattern.compile("^" + EVENT.formatted("(WARN|ERROR)"));

	private LogLines() {
	}

	/**
	 * The events written at WARN or ERROR, each with the lines that belong to it. The level column decides, not the
	 * word: the ids of a request are random and can hold "WARN" too.
	 */
	public static List<String> warningsAndErrors(String output) {
		return Stream.of(NEXT_EVENT.split(output)).filter(event -> WARNING_OR_ERROR.matcher(event).find()).toList();
	}
}
