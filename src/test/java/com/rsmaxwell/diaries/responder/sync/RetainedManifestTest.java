package com.rsmaxwell.diaries.responder.sync;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class RetainedManifestTest {
    @Test
    void emptyTreeHasAllFiveZeroCounts() {
        assertEquals("diaries/manifest", RetainedManifest.TOPIC);
        var manifest = new RetainedManifest(List.of());
        assertEquals(Map.of("diaries", 0, "pages", 0, "fragments", 0,
                "marquees", 0, "images", 0), manifest.counts());
        assertEquals("{\"schemaVersion\":1,\"counts\":{\"diaries\":0,\"pages\":0,\"fragments\":0,\"marquees\":0,\"images\":0}}",
                new String(manifest.payload(), StandardCharsets.UTF_8));
    }

    @Test
    void countsOnlyCanonicalFiltersIncludingMalformedTopics() {
        var manifest = new RetainedManifest(List.of(
                "diaries/diaries/1", "diaries/pages/2", "diaries/fragments/3",
                "diaries/marquees/4", "diaries/images/5", "diaries/images/bad-id",
                "diaries/images/", "diaries/images/5", "diaries/diaries/1/2",
                "diaries/diaries/1/2/4", "diaries/dates/2020/1/1/3",
                "diaries/years/2020/preamble/3", "diaries/people/1",
                "diaries/images/5/extra", "other/images/5", RetainedManifest.TOPIC));
        assertEquals(Map.of("diaries", 1, "pages", 1, "fragments", 1,
                "marquees", 1, "images", 3), manifest.counts());
    }

    @Test
    void additionsUpdatesAndTombstonesAreIdempotent() {
        var manifest = new RetainedManifest(List.of("diaries/images/60"));
        assertFalse(manifest.recordPublication("diaries/images/60", false));
        assertTrue(manifest.recordPublication("diaries/images/61", false));
        assertEquals(2, manifest.counts().get("images").intValue());
        assertTrue(manifest.recordPublication("diaries/images/60", true));
        assertFalse(manifest.recordPublication("diaries/images/60", true));
        assertFalse(manifest.recordPublication(RetainedManifest.TOPIC, false));
        assertEquals(1, manifest.counts().get("images").intValue());
    }

    @Test
    void onePayloadIncludesAllUpdatedCounts() {
        var manifest = new RetainedManifest(List.of("diaries/pages/2"));
        manifest.recordPublication("diaries/fragments/3", false);
        manifest.recordPublication("diaries/marquees/4", false);
        manifest.recordPublication("diaries/pages/2", true);
        assertEquals("{\"schemaVersion\":1,\"counts\":{\"diaries\":0,\"pages\":0,\"fragments\":1,\"marquees\":1,\"images\":0}}",
                new String(manifest.payload(), StandardCharsets.UTF_8));
    }
}
