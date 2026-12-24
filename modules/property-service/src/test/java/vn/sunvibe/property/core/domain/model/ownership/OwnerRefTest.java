package vn.sunvibe.property.core.domain.model.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Who owns a home, by type and id (property-create paper-owner spec 4.3). */
class OwnerRefTest {

    private static final String ID = "01OWNER0000000000000000001";
    private static final String OTHER = "01OWNER0000000000000000002";

    @Test
    void same_equalTypeAndId_true() {
        assertTrue(OwnerRef.same(OwnerRef.user(ID), OwnerRef.user(ID)));
        assertTrue(OwnerRef.same(OwnerRef.party(ID), OwnerRef.party(ID)));
        assertFalse(OwnerRef.same(OwnerRef.user(ID), OwnerRef.user(OTHER)));
        assertFalse(OwnerRef.same(OwnerRef.party(ID), OwnerRef.party(OTHER)));
        assertTrue(OwnerRef.party(ID).isParty());
        assertFalse(OwnerRef.user(ID).isParty());
    }

    @Test
    void same_sameIdOfTheOtherType_false() {
        assertFalse(OwnerRef.same(OwnerRef.user(ID), OwnerRef.party(ID)));
        assertFalse(OwnerRef.same(OwnerRef.party(ID), OwnerRef.user(ID)));
    }

    /** An owner that is not known equals nothing, not even another one that is not known. */
    @Test
    void same_unknownSide_false() {
        assertFalse(OwnerRef.same(null, OwnerRef.user(ID)));
        assertFalse(OwnerRef.same(OwnerRef.party(ID), null));
        assertFalse(OwnerRef.same(null, null));
    }

    @Test
    void ofProperty_userOwner_isTheUser() {
        assertEquals(OwnerRef.user(ID), OwnerRef.ofProperty(ID, List.of()));
        assertEquals(OwnerRef.user(ID), OwnerRef.ofProperty(ID, List.of(OwnerRef.user(OTHER))));
        assertEquals(OwnerRef.user(ID), OwnerRef.ofProperty(ID, List.of(OwnerRef.party(OTHER))));
    }

    @Test
    void ofProperty_oneRecordRow_isTheRecord() {
        assertEquals(OwnerRef.party(ID), OwnerRef.ofProperty(null, List.of(OwnerRef.party(ID))));
    }

    @Test
    void ofProperty_noRowTwoRowsOrAUserRow_unknown() {
        assertNull(OwnerRef.ofProperty(null, List.of()));
        assertNull(OwnerRef.ofProperty(null, List.of(OwnerRef.party(ID), OwnerRef.party(OTHER))));
        assertNull(OwnerRef.ofProperty(null, List.of(OwnerRef.party(ID), OwnerRef.party(ID))));
        assertNull(OwnerRef.ofProperty(null, List.of(OwnerRef.user(OTHER), OwnerRef.party(ID))));
        assertNull(OwnerRef.ofProperty(null, List.of(OwnerRef.user(ID))));
    }

    @Test
    void toString_hidesTheId() {
        assertEquals("OwnerRef[PARTY]", OwnerRef.party(ID).toString());
        assertEquals("OwnerRef[USER]", OwnerRef.user(ID).toString());
    }

    @Test
    void create_withoutTypeOrId_throws() {
        assertThrows(IllegalArgumentException.class, () -> new OwnerRef(null, ID));
        assertThrows(IllegalArgumentException.class, () -> OwnerRef.user(null));
        assertThrows(IllegalArgumentException.class, () -> OwnerRef.party(null));
    }
}
