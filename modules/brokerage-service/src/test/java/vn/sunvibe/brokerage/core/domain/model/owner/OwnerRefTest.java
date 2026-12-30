package vn.sunvibe.brokerage.core.domain.model.owner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The landlord of a home or of an agreement (brokerage-agreement BR-4, BR-17; criteria OW-4, OW-5, RE-8): an account or a
 * landlord record, compared by its type and its id together, never named in a text.
 */
class OwnerRefTest {

    private static final String ID = "01JOWNER000000000000000000";

    /** OW-4: a type this server does not know, or a part that is missing, is no landlord. */
    @Test
    void ofCodeOrNull_eachTypeElseNull() {
        assertEquals(OwnerRef.user(ID), OwnerRef.ofCodeOrNull("USER", ID));
        assertEquals(OwnerRef.party(ID), OwnerRef.ofCodeOrNull("PARTY", ID));

        assertNull(OwnerRef.ofCodeOrNull("COMPANY", ID), "an unknown code");
        assertNull(OwnerRef.ofCodeOrNull("user", ID), "a code in other letters");
        assertNull(OwnerRef.ofCodeOrNull(null, ID), "no type");
        assertNull(OwnerRef.ofCodeOrNull("USER", null), "no id");
        assertNull(OwnerRef.ofCodeOrNull("PARTY", " "), "a blank id");
        assertNull(OwnerRef.ofCodeOrNull(null, null), "neither");
    }

    @Test
    void new_partMissing_refused() {
        assertThrows(IllegalArgumentException.class, () -> new OwnerRef(null, ID));
        assertThrows(IllegalArgumentException.class, () -> new OwnerRef(OwnerType.USER, null));
        assertThrows(IllegalArgumentException.class, () -> new OwnerRef(OwnerType.PARTY, " "));
    }

    /** OW-5: an account and a record with one id string are two landlords, asked in either direction. */
    @Test
    void same_typeAndId_bothCompared() {
        assertTrue(OwnerRef.same(OwnerRef.user(ID), OwnerRef.user(ID)));
        assertTrue(OwnerRef.same(OwnerRef.party(ID), OwnerRef.party(ID)));

        assertFalse(OwnerRef.same(OwnerRef.user(ID), OwnerRef.party(ID)), "an account and a record");
        assertFalse(OwnerRef.same(OwnerRef.party(ID), OwnerRef.user(ID)), "a record and an account");
        assertFalse(OwnerRef.same(OwnerRef.user(ID), OwnerRef.user("01JOTHER000000000000000000")), "two accounts");
        assertFalse(OwnerRef.same(OwnerRef.party(ID), OwnerRef.party("01JOTHER000000000000000000")), "two records");
    }

    /** OW-4: a landlord that is not known is nobody's match, not even another one's that is not known. */
    @Test
    void same_missingOnEitherSide_false() {
        assertFalse(OwnerRef.same(OwnerRef.user(ID), null));
        assertFalse(OwnerRef.same(null, OwnerRef.party(ID)));
        assertFalse(OwnerRef.same(null, null), "both missing");
    }

    @Test
    void ids_onlyOfTheirType() {
        assertEquals(ID, OwnerRef.user(ID).userIdOrNull());
        assertNull(OwnerRef.user(ID).partyIdOrNull());
        assertEquals(ID, OwnerRef.party(ID).partyIdOrNull());
        assertNull(OwnerRef.party(ID).userIdOrNull());
    }

    /** RE-8 (brokerage-agreement BR-17): the text gives the type and not the landlord. */
    @Test
    void toString_typeOnly() {
        assertEquals("OwnerRef[USER]", OwnerRef.user(ID).toString());
        assertEquals("OwnerRef[PARTY]", OwnerRef.party(ID).toString());
    }
}
