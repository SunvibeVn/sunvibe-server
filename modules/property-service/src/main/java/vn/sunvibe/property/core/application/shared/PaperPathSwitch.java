package vn.sunvibe.property.core.application.shared;

/**
 * Whether a new intake takes its owner from paper (property-create paper-owner spec 4.8): the switch of the paper path
 * together with the switch of the intake.
 */
public interface PaperPathSwitch {

    boolean on();
}
