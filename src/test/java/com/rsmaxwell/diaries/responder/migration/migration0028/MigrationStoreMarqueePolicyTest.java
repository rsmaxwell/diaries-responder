package com.rsmaxwell.diaries.responder.migration.migration0028;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 0028 owner-approved policy: placement may change, association may not. */
class MigrationStoreMarqueePolicyTest {
    private static ReviewedInputs.Item withMarquee() {
        return new ReviewedInputs.Item(1251,
                Map.of("fragment_id", "1251", "disposition", "CONVERT_TO_IMAGE", "marquee_id", "1197"),
                Map.of(),
                Map.of("marquee_handling", "PRESERVE", "source_marquee_id", "1197",
                        "source_marquee_page_id", "893", "source_marquee_version", "0",
                        "approved_page_id", "893"));
    }
    private static ReviewedInputs.Item withoutMarquee() {
        return new ReviewedInputs.Item(84,
                Map.of("fragment_id", "84", "disposition", "CONVERT_TO_IMAGE", "marquee_id", ""),
                Map.of(), Map.of("marquee_handling", "NOT_APPLICABLE", "approved_page_id", "692"));
    }
    private static MigrationStore.Source source(long fragment, Long marqueeId,
            Long pageId, Long marqueeVersion, Double x, Double y, Double width, Double height) {
        return new MigrationStore.Source(fragment, 0, null, null, null, 1829, 1, 1,
                BigDecimal.ONE, "", null, false, marqueeId, pageId, marqueeVersion,
                x, y, width, height);
    }
    private static MigrationStore.Source original() {
        return source(1251, 1197L, 893L, 0L, 100.0, 100.0, 2254.8, 977.9);
    }
    @Test void unchangedPreservedMarqueeAccepted() {
        assertDoesNotThrow(() -> MigrationStore.checkMarqueeSafety(withMarquee(), original()));
    }
    @Test void movedAndResizedMarqueeWithIncreasedVersionAccepted() {
        assertDoesNotThrow(() -> MigrationStore.checkMarqueeSafety(withMarquee(),
                source(1251,1197L,893L,5L,154.2,85.0,2025.0,1002.3)));
    }
    @Test void missingPreviouslyPresentMarqueeRejected() {
        assertThrows(IllegalArgumentException.class, () -> MigrationStore.checkMarqueeSafety(withMarquee(),
                source(1251,null,null,null,null,null,null,null)));
    }
    @Test void unexpectedNewMarqueeRejected() {
        assertThrows(IllegalArgumentException.class, () -> MigrationStore.checkMarqueeSafety(withoutMarquee(),
                source(84,2000L,692L,0L,10.0,10.0,200.0,100.0)));
    }
    @Test void replacedMarqueeRejected() {
        assertThrows(IllegalArgumentException.class, () -> MigrationStore.checkMarqueeSafety(withMarquee(),
                source(1251,1200L,893L,5L,100.0,100.0,2254.8,977.9)));
    }
    @Test void changedMarqueePageRejected() {
        assertThrows(IllegalArgumentException.class, () -> MigrationStore.checkMarqueeSafety(withMarquee(),
                source(1251,1197L,894L,5L,100.0,100.0,2254.8,977.9)));
    }
    @Test void backwardsMarqueeVersionRejected() {
        assertThrows(IllegalArgumentException.class, () -> MigrationStore.checkMarqueeSafety(withMarquee(),
                source(1251,1197L,893L,-1L,100.0,100.0,2254.8,977.9)));
    }
    @Test void missingOrInvalidGeometryRejected() {
        assertThrows(IllegalArgumentException.class, () -> MigrationStore.checkMarqueeSafety(withMarquee(),
                source(1251,1197L,893L,2L,null,100.0,2254.8,977.9)));
        assertThrows(IllegalArgumentException.class, () -> MigrationStore.checkMarqueeSafety(withMarquee(),
                source(1251,1197L,893L,2L,Double.NaN,100.0,2254.8,977.9)));
    }
    @Test void conversionMustNotModifyCurrentGeometryOrVersion() {
        var before=source(1251,1197L,893L,5L,154.2,85.0,2025.0,1002.3);
        var same=source(1251,1197L,893L,5L,154.2,85.0,2025.0,1002.3);
        var changed=source(1251,1197L,893L,5L,155.2,85.0,2025.0,1002.3);
        var bumped=source(1251,1197L,893L,6L,154.2,85.0,2025.0,1002.3);
        assertDoesNotThrow(() -> MigrationStore.checkMarqueeUnchangedDuringConversion(before, same));
        assertThrows(IllegalArgumentException.class,
                () -> MigrationStore.checkMarqueeUnchangedDuringConversion(before, changed));
        assertThrows(IllegalArgumentException.class,
                () -> MigrationStore.checkMarqueeUnchangedDuringConversion(before, bumped));
    }
    @Test void absentMarqueeRemainsAbsentAccepted() {
        assertDoesNotThrow(() -> MigrationStore.checkMarqueeSafety(withoutMarquee(),
                source(84,null,null,null,null,null,null,null)));
    }
}
