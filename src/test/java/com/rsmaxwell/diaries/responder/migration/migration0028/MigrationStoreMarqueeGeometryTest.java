package com.rsmaxwell.diaries.responder.migration.migration0028;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

/** Real 2026-11-21 frozen Step 1 Marquee fixtures, no database writes. */
class MigrationStoreMarqueeGeometryTest {
    @Test void wholeValuedCoordinatesHaveFrozenJsonRepresentation() throws Exception {
        // Fragment 1251 / Marquee 1197: frozen x and y are JSON 100, not 100.0.
        assertEquals("e43a00a57194a2d7eeafce84c43f6be7942ce7154dfc3aef74c950b0095d02e9",
                MigrationStore.marqueeHash(1197,893,0,100.0,100.0,2254.8,977.9));
    }

    @Test void wholeValuedWidthHasFrozenJsonRepresentation() throws Exception {
        // Fragment 1373 / Marquee 1319: frozen width is JSON 2322, not 2322.0.
        assertEquals("e707f2850c7fba4e7c62e166e03082a1ae2cd7e0f38e76c61588ad119a0ee731",
                MigrationStore.marqueeHash(1319,920,0,100.0,100.0,2322.0,975.04));
    }

    @Test void geometryChangesAffectHistoricalHashButAreNotMigrationBlockers() throws Exception {
        String accepted=MigrationStore.marqueeHash(1197,893,0,100,100,2254.8,977.9);
        assertNotEquals(accepted,MigrationStore.marqueeHash(1197,893,0,100,100,2254.9,977.9));
        assertNotEquals(accepted,MigrationStore.marqueeHash(1197,894,0,100,100,2254.8,977.9));
        assertNotEquals(accepted,MigrationStore.marqueeHash(1197,893,1,100,100,2254.8,977.9));
    }

    @Test void nonFiniteCoordinateRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> MigrationStore.marqueeHash(1197,893,0,100,100,Double.NaN,977.9));
    }
}
