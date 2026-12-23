package vn.sunvibe.listing.core.application.shared.external.account;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PhotographerFactsTest {

    /** SV-375 (2): the name never reaches a log, so the text of the record holds the account's id only. */
    @Test
    void toString_idOnly() {
        assertEquals("PhotographerFacts[userId=01PHOTOGRAPHER000000000001]",
                new PhotographerFacts("01PHOTOGRAPHER000000000001", "Nguyễn Văn An").toString());
    }
}
