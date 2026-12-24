package vn.sunvibe.acquisition.core.application.usecase.inventory;

/** The phone of a lead, +84 and 9 digits. */
public record LeadPhoneView(String phone) {

    /** The phone is personal data: never print it. */
    @Override
    public String toString() {
        return "LeadPhoneView[hidden]";
    }
}
