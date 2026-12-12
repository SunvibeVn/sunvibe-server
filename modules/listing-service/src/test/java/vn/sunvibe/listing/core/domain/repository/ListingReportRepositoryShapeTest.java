package vn.sunvibe.listing.core.domain.repository;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Stored reports stay unread (listing-detail E07-S3 spec E07S3-D4; US-8 AC-4, BR-12): the report repository declares
 * only the read of the reported listing and the guarded add. A method that reads, exports or deletes a report needs a
 * deliberate change of this test.
 */
class ListingReportRepositoryShapeTest {

    @Test
    void domainRepository_declaresOnlyReadOfListingAndGuardedAdd_twoMethods() {
        List<String> names = Arrays.stream(ListingReportDomainRepository.class.getDeclaredMethods())
                .filter(method -> !method.isSynthetic())
                .map(Method::getName)
                .sorted()
                .toList();

        assertEquals(List.of("addUnlessRepeated", "findReportedListing"), names);
    }
}
