package vn.sunvibe.property.core.presentation.dto.request.landlord;

import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What the bodies of a check share with the domain (property-create paper-owner spec 7.1). */
class PaperCheckRequestsTest {

    @Test
    void numbersUsed_limitIsTheEnum() throws Exception {
        Size limit = PaperCheckRequest.class.getDeclaredField("numbersUsed").getAnnotation(Size.class);

        assertEquals(CheckNumber.values().length, limit.max());
    }

    /** Evidence keeps the sender as text, so a value of its own would be found by the database only. */
    @Test
    void refuse_senderValues_areLeadSenderAndNotAsked() {
        List<String> expected = new ArrayList<>(Stream.of(LeadSender.values()).map(Enum::name).toList());
        expected.add("NOT_ASKED");

        assertEquals(expected, Stream.of(PaperCheckRefusalRequest.Sender.values()).map(Enum::name).toList());
    }
}
