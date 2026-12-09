package vn.sunvibe.survey.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import vn.sunvibe.survey.core.application.shared.external.media.ImageNormalizer.NormalizeResult;
import vn.sunvibe.survey.core.infrastructure.media.processor.IsolatedProcessorClient;

/**
 * The processor client's reason filter (survey-media spec 4.5, A-7, A-28): a REJECTED answer with one of the six content
 * reasons is forwarded with that reason; any other code (a survey lifecycle reason, an unknown one, or a content reason
 * in another case) fails closed as PROCESSOR_BAD_REASON. A pin of the filter before and after the media clients move into
 * the media library (ADR-013 decision 2).
 */
class IsolatedProcessorClientReasonTest {

	private FakeProcessor processor;
	private IsolatedProcessorClient client;

	@BeforeEach
	void start() throws IOException {
		processor = new FakeProcessor();
		client = new IsolatedProcessorClient("127.0.0.1", processor.port(), "dev-8.16.1", Duration.ofSeconds(3),
				Duration.ofSeconds(10));
	}

	@AfterEach
	void stop() throws IOException {
		processor.close();
	}

	@ParameterizedTest
	@ValueSource(strings = {"UNSUPPORTED_FORMAT", "UNREADABLE", "ANIMATED", "MOTION_PHOTO", "COMPOSITE_FILE",
			"TOO_MANY_PIXELS"})
	void normalize_rejectedWithContentReason_answersRejectedWithThatReason(String code) {
		processor.rejecting(code);

		NormalizeResult.Rejected rejected = assertInstanceOf(NormalizeResult.Rejected.class, normalize());
		assertEquals(code, rejected.reason().name());
	}

	@ParameterizedTest
	@ValueSource(strings = {"MALWARE_DETECTED", "SCAN_LIMIT_EXCEEDED", "PROCESSING_UNAVAILABLE", "REMOVED",
			"CONTENT_NOT_RECEIVED", "NOT_A_REASON", "animated"})
	void normalize_rejectedWithOtherCode_failsBadReason(String code) {
		processor.rejecting(code);

		assertEquals(new NormalizeResult.Failed("PROCESSOR_BAD_REASON"), normalize());
	}

	private NormalizeResult normalize() {
		return client.normalize(new ByteArrayInputStream(new byte[16]), 16);
	}
}
