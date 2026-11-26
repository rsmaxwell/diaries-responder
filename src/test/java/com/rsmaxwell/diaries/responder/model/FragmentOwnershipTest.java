package com.rsmaxwell.diaries.responder.model;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

class FragmentOwnershipTest {
    @Test void datedRequiresPage() {
        assertDoesNotThrow(() -> FragmentOwnership.requireValid(FragmentPlacement.DATED, 100L, 1L, 1828, null));
        assertThrows(IllegalArgumentException.class,
                () -> FragmentOwnership.requireValid(FragmentPlacement.DATED, null, 1L, 1828, null));
    }

    @Test void annualCannotHavePageOrMarquee() {
        for (FragmentPlacement placement : new FragmentPlacement[]{FragmentPlacement.PREAMBLE, FragmentPlacement.POSTAMBLE}) {
            assertDoesNotThrow(() -> FragmentOwnership.requireValid(placement, null, 1L, 1828, null));
            assertThrows(IllegalArgumentException.class,
                    () -> FragmentOwnership.requireValid(placement, 100L, 1L, 1828, null));
            assertThrows(IllegalArgumentException.class,
                    () -> FragmentOwnership.requireValid(placement, null, 1L, 1828, 2L));
        }
    }

    @Test void everyPlacementRequiresExplicitDiaryAndYear() {
        assertThrows(IllegalArgumentException.class,
                () -> FragmentOwnership.requireValid(FragmentPlacement.PREAMBLE, null, null, 1828, null));
        assertThrows(IllegalArgumentException.class,
                () -> FragmentOwnership.requireValid(FragmentPlacement.POSTAMBLE, null, 1L, null, null));
    }
}
