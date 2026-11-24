package com.rsmaxwell.diaries.responder.migration.migration0028;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ReviewedInputsTest {
    @Test void blankLegacyFlagsMeanNoDestructivePermission() {
        assertTrue(ReviewedInputs.noDestructiveApproval(""));
        assertTrue(ReviewedInputs.noDestructiveApproval("NO"));
    }

    @Test void explicitOrMalformedPermissionFailsClosed() {
        assertFalse(ReviewedInputs.noDestructiveApproval("YES"));
        assertFalse(ReviewedInputs.noDestructiveApproval("APPROVED"));
        assertFalse(ReviewedInputs.noDestructiveApproval("no"));
        assertFalse(ReviewedInputs.noDestructiveApproval(" "));
        assertFalse(ReviewedInputs.noDestructiveApproval(null));
    }
}
