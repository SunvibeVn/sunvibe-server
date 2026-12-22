package vn.sunvibe.acquisition.core.testsupport;

import vn.sunvibe.acquisition.core.application.shared.lock.TerritoryLockPort;

import java.util.ArrayList;
import java.util.List;

/** Fake of the ward lock that records the wards locked, in order. */
public class RecordingTerritoryLock implements TerritoryLockPort {

    private final List<String> wards = new ArrayList<>();

    public List<String> wards() {
        return List.copyOf(wards);
    }

    @Override
    public void lockWard(String wardCode) {
        wards.add(wardCode);
    }
}
