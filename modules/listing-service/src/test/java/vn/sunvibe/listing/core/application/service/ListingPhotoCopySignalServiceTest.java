package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository.Stored;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.shared.transaction.ChangeInProgressException;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.LISTING;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.ON;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.row;

/**
 * The use case of the first consumer (listing-publish E06-S14 spec 5.3): a listing's signal costs nothing without a public
 * store and one statement without photos; otherwise the copies converge in one command transaction (SV-472).
 */
class ListingPhotoCopySignalServiceTest {

    private final PhotoCopyWorld world = new PhotoCopyWorld();
    private int transactions;

    @Test
    void converge_noStore_noStatement() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.ready.live(1, 1);
        world.calls.clear();

        service(PhotoPublicationSettings.OFF).converge(LISTING);

        assertAll(
                () -> assertEquals(List.of(), world.calls),
                () -> assertEquals(List.of(), world.listings.calls()),
                () -> assertEquals(0, transactions),
                () -> assertEquals(List.of(row(1, PhotoCopyState.LIVE)), world.recorded()));
    }

    @Test
    void converge_noPhotoWork_noTransaction() {
        service(ON).converge(LISTING);

        assertAll(
                () -> assertEquals(List.of("hasPhotoWork"), world.calls),
                () -> assertEquals(List.of(), world.listings.calls()),
                () -> assertEquals(0, transactions));
    }

    /** ADR-014 decision 6: a repeated signal says "read again", and there is nothing new to read. */
    @Test
    void signal_secondEqualEvent_writesNothing() {
        world.confirmedBefore(Instant.now(), 3);
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        ListingPhotoCopySignalService service = service(ON);
        service.converge(LISTING);
        List<Stored> first = world.copies.stored();
        world.calls.clear();

        service.converge(LISTING);

        assertAll(
                () -> assertEquals(1, first.size()),
                () -> assertEquals(first, world.copies.stored()),
                () -> assertEquals(List.of("hasPhotoWork", "lockRow", "reviews", "findReadyPhotos"), world.calls),
                () -> assertEquals(2, transactions));
    }

    /** SV-472: a row held for too long ends the delivery, and the outbox delivers again. */
    @Test
    void converge_rowHeld_changeInProgressGoesOut() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        InMemoryListingRepository held = new InMemoryListingRepository() {
            @Override
            public Optional<Long> lockRow(String listingId) {
                throw new PessimisticLockingFailureException("the row is held");
            }
        };
        CommandTransaction transaction = new CommandTransaction(new NoLockWaits() {
            @Override
            public boolean isWaitEnded(RuntimeException failure) {
                return failure instanceof PessimisticLockingFailureException;
            }
        }, new NoDatabaseTransactions());
        ListingPhotoCopySignalService service = new ListingPhotoCopySignalService(world.copies,
                new PhotoCopySteps(held, world.photos, world.copies, world.conditions(), world.rights, ON, world.outbox),
                transaction, ON);

        assertThrows(ChangeInProgressException.class, () -> service.converge(LISTING));
        assertEquals(List.of(), world.copies.stored());
    }

    private ListingPhotoCopySignalService service(PhotoPublicationSettings settings) {
        CommandTransaction transaction = new CommandTransaction(new NoLockWaits() {
            @Override
            public void begin() {
                transactions++;
            }
        }, new NoDatabaseTransactions());
        return new ListingPhotoCopySignalService(world.copies, world.steps(settings), transaction, settings);
    }
}
