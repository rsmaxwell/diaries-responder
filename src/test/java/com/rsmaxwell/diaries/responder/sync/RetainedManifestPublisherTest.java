package com.rsmaxwell.diaries.responder.sync;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RetainedManifestPublisherTest {
    private static final String IMAGE = "diaries/images/60";
    private static final byte[] DATA = {1};
    private static final byte[] DELETE = {};

    @Test
    void onlyMembershipChangesPublishManifestAfterDataAcknowledgement() throws Exception {
        var manifest = new RetainedManifest(List.of());
        var calls = new ArrayList<String>();
        var publisher = new RetainedManifestPublisher(manifest, (topic, payload) -> {
            calls.add(topic);
            if (RetainedManifest.TOPIC.equals(topic)) {
                assertEquals(new String(manifest.payload(), StandardCharsets.UTF_8),
                        new String(payload, StandardCharsets.UTF_8));
            }
        });
        publisher.publish(IMAGE, DATA);
        assertEquals(1, manifest.counts().get("images"));
        publisher.publish(IMAGE, DATA);
        publisher.publish(IMAGE, DELETE);
        assertEquals(0, manifest.counts().get("images"));
        publisher.publish(IMAGE, DELETE);
        assertEquals(List.of(IMAGE, RetainedManifest.TOPIC, IMAGE, IMAGE,
                RetainedManifest.TOPIC, IMAGE), calls);
    }

    @Test
    void failedDataAcknowledgementDoesNotChangeCountsAndRequiresRecovery() {
        var manifest = new RetainedManifest(List.of());
        var calls = new ArrayList<String>();
        var publisher = new RetainedManifestPublisher(manifest, (topic, payload) -> {
            calls.add(topic);
            if (IMAGE.equals(topic)) throw new java.io.IOException("data ACK failed");
            assertEquals(0, payload.length, "Only invalidation may follow failure");
        });
        assertThrows(IllegalStateException.class, () -> publisher.publish(IMAGE, DATA));
        assertEquals(0, manifest.counts().get("images"));
        assertThrows(IllegalStateException.class, () -> publisher.publish(IMAGE, DATA));
        assertEquals(List.of(IMAGE, RetainedManifest.TOPIC), calls);
    }

    @Test
    void failedManifestAcknowledgementInvalidatesAndRequiresRecovery() {
        var manifest = new RetainedManifest(List.of());
        var calls = new ArrayList<String>();
        var publisher = new RetainedManifestPublisher(manifest, (topic, payload) -> {
            calls.add(topic);
            if (RetainedManifest.TOPIC.equals(topic) && payload.length != 0) {
                throw new java.io.IOException("manifest ACK failed");
            }
        });
        assertThrows(IllegalStateException.class, () -> publisher.publish(IMAGE, DATA));
        assertEquals(1, manifest.counts().get("images"), "Data was acknowledged");
        assertThrows(IllegalStateException.class, () -> publisher.publish(IMAGE, DATA));
        assertEquals(List.of(IMAGE, RetainedManifest.TOPIC, RetainedManifest.TOPIC), calls);
    }

    @Test
    void noncanonicalTopicsCannotEnterManagedPath() {
        var manifest = new RetainedManifest(List.of());
        var publisher = new RetainedManifestPublisher(manifest, (topic, payload) -> fail("Unexpected publication"));
        assertThrows(IllegalArgumentException.class,
                () -> publisher.publish("diaries/diaries/1/2", DATA));
        assertThrows(IllegalArgumentException.class,
                () -> publisher.publish(RetainedManifest.TOPIC, DATA));
    }

    @Test
    void invalidationFailureIsPreservedAndFurtherUpdatesAreBlocked() {
        var manifest = new RetainedManifest(List.of());
        var calls = new ArrayList<String>();
        var publisher = new RetainedManifestPublisher(manifest, (topic, payload) -> {
            calls.add(topic);
            throw new java.io.IOException(topic);
        });
        var failure = assertThrows(IllegalStateException.class, () -> publisher.publish(IMAGE, DATA));
        assertEquals(1, failure.getCause().getSuppressed().length);
        assertThrows(IllegalStateException.class, () -> publisher.publish(IMAGE, DATA));
        assertEquals(List.of(IMAGE, RetainedManifest.TOPIC), calls);
    }
}
