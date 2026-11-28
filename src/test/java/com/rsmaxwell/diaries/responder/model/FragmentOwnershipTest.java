package com.rsmaxwell.diaries.responder.model;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
class FragmentOwnershipTest {
    @Test void datedRequiresPhysicalOwnershipAndDate() {
        assertDoesNotThrow(() -> FragmentOwnership.requireValid(FragmentPlacement.DATED, 100L, 1L, 1828, 1, 1, null));
        assertThrows(IllegalArgumentException.class, () -> FragmentOwnership.requireValid(FragmentPlacement.DATED, null, 1L, 1828, 1, 1, null));
        assertThrows(IllegalArgumentException.class, () -> FragmentOwnership.requireValid(FragmentPlacement.DATED, 100L, 1L, 1828, null, null, null));
    }
    @Test void annualRequiresCalendarYearOnly() {
        for (FragmentPlacement placement : new FragmentPlacement[]{FragmentPlacement.PREAMBLE, FragmentPlacement.EPILOGUE}) {
            assertDoesNotThrow(() -> FragmentOwnership.requireValid(placement, null, null, 1828, null, null, null));
            assertThrows(IllegalArgumentException.class, () -> FragmentOwnership.requireValid(placement, null, 1L, 1828, null, null, null));
            assertThrows(IllegalArgumentException.class, () -> FragmentOwnership.requireValid(placement, 100L, null, 1828, null, null, null));
            assertThrows(IllegalArgumentException.class, () -> FragmentOwnership.requireValid(placement, null, null, 1828, 1, 1, null));
            assertThrows(IllegalArgumentException.class, () -> FragmentOwnership.requireValid(placement, null, null, null, null, null, null));
        }
    }
}
