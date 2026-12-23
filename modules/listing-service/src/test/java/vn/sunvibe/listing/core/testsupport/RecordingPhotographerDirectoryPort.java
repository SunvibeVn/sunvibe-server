package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.account.PhotographerDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.account.PhotographerFacts;

import java.util.ArrayList;
import java.util.List;

/** The active staff put in, in that order; records each id asked. */
public class RecordingPhotographerDirectoryPort implements PhotographerDirectoryPort {

    private final List<PhotographerFacts> staff = new ArrayList<>();
    private final List<String> asked = new ArrayList<>();

    public RecordingPhotographerDirectoryPort with(String userId, String displayName) {
        staff.add(new PhotographerFacts(userId, displayName));
        return this;
    }

    public List<String> asked() {
        return List.copyOf(asked);
    }

    @Override
    public boolean isActiveStaff(String userId) {
        asked.add(userId);
        return staff.stream().anyMatch(account -> account.userId().equals(userId));
    }

    @Override
    public List<PhotographerFacts> activeStaff() {
        return List.copyOf(staff);
    }
}
