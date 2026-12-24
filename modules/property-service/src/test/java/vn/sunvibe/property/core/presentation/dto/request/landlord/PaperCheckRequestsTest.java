package vn.sunvibe.property.core.presentation.dto.request.landlord;

import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;


import static org.junit.jupiter.api.Assertions.assertEquals;

/** What the bodies of a check share with the domain (property-create paper-owner spec 7.1). */
class PaperCheckRequestsTest {

    @Test
    void numbersUsed_limitIsTheEnum() throws Exception {
        Size limit = PaperCheckRequest.class.getDeclaredField("numbersUsed").getAnnotation(Size.class);

        assertEquals(CheckNumber.values().length, limit.max());
    }
}
