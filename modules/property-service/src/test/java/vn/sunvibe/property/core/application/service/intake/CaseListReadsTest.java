package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A list is read in parts, so that the rows held at once do not grow with it. */
class CaseListReadsTest {

    /** How many cases were asked about when the rows were let go, each time. */
    private final List<Integer> released = new ArrayList<>();
    private int asked;
    private final CaseListReads lists = new CaseListReads(null, null, null, null, null, null, null, null, null, null,
            () -> released.add(asked));

    private static DuplicateCase item(int number) {
        String id = String.format("CASE%05d", number);
        return DuplicateCase.open(id, "INTAKE", "HOME", null, "P:" + id, "scope", null, CaseSignal.ADDRESS,
                Instant.parse("2026-12-24T02:00:00Z"));
    }

    @Test
    void keep_longList_partsOfTheirOwnReads() {
        List<DuplicateCase> items = IntStream.range(0, 2 * CaseListReads.CASES + 1).mapToObj(CaseListReadsTest::item).toList();
        Map<CaseReads, Integer> casesByReads = new LinkedHashMap<>();

        List<DuplicateCase> kept = lists.keep(items, (item, reads) -> {
            casesByReads.merge(reads, 1, Integer::sum);
            return !item.getId().endsWith("7");
        });

        assertEquals(items.stream().filter(item -> !item.getId().endsWith("7")).toList(), kept, "in their order");
        assertEquals(List.of(250, 250, 1), List.copyOf(casesByReads.values()));
        assertEquals(List.of(), lists.keep(List.of(), (item, reads) -> true));
    }

    /** The last part too: what comes after the list, its page for one, starts without the rows of the parts. */
    @Test
    void keep_severalParts_rowsReleasedAfterEachPart() {
        List<DuplicateCase> items = IntStream.range(0, 2 * CaseListReads.CASES + 1).mapToObj(CaseListReadsTest::item).toList();

        lists.keep(items, (item, reads) -> {
            asked++;
            return true;
        });

        assertEquals(List.of(250, 500, 501), released);
    }

    /** Nobody can say who made that survey: this is told apart from a survey that somebody made. */
    @Test
    void visitors_withoutAnAnswer_absent() {
        SourceVisitorFacts known = new SourceVisitorFacts("01PERFORMED", "01RECORDED");
        CaseReads reads = new CaseListReads(null, null, null, null, null, null, null, null,
                revisions -> Map.of("01KNOWN", known), null, () -> { }).of(List.of());

        assertEquals(Optional.of(known), reads.visitorsOf("01KNOWN"));
        assertEquals(Optional.empty(), reads.visitorsOf("01UNKNOWN"));
    }
}
