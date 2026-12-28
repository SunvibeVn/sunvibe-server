package vn.sunvibe.property.core.application.shared.external.user;

import java.util.Collection;
import java.util.Map;

/**
 * The full names of staff accounts, owned by auth-service, for who recorded what a landlord said (property-create paper-owner
 * spec 7.1). The adapter lives in the app module (ADR-009). Only staff who acted on a lead the caller may read are asked for,
 * never an owner.
 */
public interface StaffDirectoryPort {

    /**
     * The full name of each account with one of these ids, locked, deleted and role-less accounts included; an unknown id is
     * absent. An empty collection asks nothing.
     */
    Map<String, String> displayNames(Collection<String> userIds);
}
