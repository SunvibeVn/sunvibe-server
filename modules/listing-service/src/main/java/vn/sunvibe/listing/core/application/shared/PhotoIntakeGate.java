package vn.sunvibe.listing.core.application.shared;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.domain.repository.PhotoIntakeHealthDomainRepository;

import java.time.Instant;

/**
 * Whether listing takes photos now (ADR-013 decision 2; listing-publish E06-S13 spec 3.7): one read of the health row,
 * asked at each new photo, at the start and at the end of its upload. It writes nothing; {@link PhotoHealthProbes} does.
 */
@Component
public final class PhotoIntakeGate {

    private final PhotoIntakeHealthDomainRepository health;

    public PhotoIntakeGate(PhotoIntakeHealthDomainRepository health) {
        this.health = health;
    }

    public boolean open(Instant now) {
        return health.read().accepts(now);
    }
}
