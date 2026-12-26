package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The log filter of the lock-wait tests. */
class LogLinesTest {

	/** The request id, in the second bracket, is the one of a CI run in which the word in it made a test fail. */
	private static final String DEBUG_WITH_THE_WORD = "2026-12-26T15:54:23.449Z DEBUG 2541 --- [sunvibe-server]"
			+ " [o-auto-5-exec-7] [01MASGYWARY2C557J94E7M3S5F] [01MASGYWARN2HTASAQ544TAYPZ] v.s.a.F : Authenticated user\n";
	private static final String WARNING = "2026-12-26T15:54:23.450Z  WARN 2541 --- [sunvibe-server] [main] [] [] v.s.A :"
			+ " refused\n";
	private static final String ERROR = "2026-12-26T15:54:23.451Z ERROR 2541 --- [sunvibe-server] [main] [] [] v.s.A :"
			+ " failed\njava.lang.IllegalStateException: with its own line\n";

	@Test
	void warningsAndErrors_theWordInARequestId_isNoLevel() {
		assertEquals(List.of(), LogLines.warningsAndErrors(DEBUG_WITH_THE_WORD));
	}

	@Test
	void warningsAndErrors_eventsOfBothLevels_withTheLinesThatBelongToThem() {
		assertEquals(List.of(WARNING, ERROR), LogLines.warningsAndErrors(
				"a banner line\n" + DEBUG_WITH_THE_WORD + WARNING + DEBUG_WITH_THE_WORD + ERROR + DEBUG_WITH_THE_WORD));
	}
}
