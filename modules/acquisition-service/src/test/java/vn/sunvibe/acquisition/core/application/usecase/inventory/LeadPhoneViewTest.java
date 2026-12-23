package vn.sunvibe.acquisition.core.application.usecase.inventory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The phone of a lead never reaches a log through its record (property-create paper-owner spec 9.3). */
class LeadPhoneViewTest {

    @Test
    void toString_hidesThePhone() {
        assertEquals("LeadPhoneView[hidden]", new LeadPhoneView("+84900000001").toString());
    }
}
