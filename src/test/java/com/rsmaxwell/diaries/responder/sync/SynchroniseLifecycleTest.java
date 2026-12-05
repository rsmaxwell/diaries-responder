package com.rsmaxwell.diaries.responder.sync;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Exercises the same ownership/publication orchestration used by perform(). */
class SynchroniseLifecycleTest {
    private static final class Scenario {
        final List<String> events = new ArrayList<>();
        final RetainedManifest candidate = new RetainedManifest(List.of("diaries/diaries/1"));
        final Resource publisher = new Resource("publisher");
        final Resource subscriber = new Resource("subscriber");
        Exception publisherOpenFailure;
        Exception subscriberOpenFailure;
        Exception reconcileFailure;
        Exception publishFailure;
        RetainedManifest acknowledgedManifest;
        RetainedManifest recordedManifest;
        boolean startupMayProceed;

        final class Resource implements AutoCloseable {
            final String name;
            Exception closeFailure;
            boolean closed;
            Resource(String name) { this.name = name; }
            @Override public void close() throws Exception {
                events.add(name + "-close");
                if (closeFailure != null) throw closeFailure;
                closed = true;
            }
        }

        void run() throws Exception {
            Synchronise.runLifecycle(
                    () -> {
                        events.add("publisher-open");
                        if (publisherOpenFailure != null) throw publisherOpenFailure;
                        return publisher;
                    },
                    () -> {
                        events.add("subscriber-open");
                        if (subscriberOpenFailure != null) throw subscriberOpenFailure;
                        return subscriber;
                    },
                    (pub, sub) -> {
                        assertSame(publisher, pub);
                        assertSame(subscriber, sub);
                        assertFalse(pub.closed);
                        assertFalse(sub.closed);
                        events.add("reconcile");
                        if (reconcileFailure != null) throw reconcileFailure;
                        return candidate;
                    },
                    (pub, manifest) -> {
                        assertSame(publisher, pub);
                        assertSame(candidate, manifest);
                        assertFalse(pub.closed);
                        assertFalse(subscriber.closed);
                        events.add("publish-attempt");
                        if (publishFailure != null) throw publishFailure;
                        acknowledgedManifest = manifest;
                        events.add("publish-ack");
                    },
                    manifest -> {
                        assertSame(acknowledgedManifest, manifest);
                        recordedManifest = manifest;
                        events.add("record-manifest");
                    });
            // Mirrors the caller's success gate, not actual RPC startup.
            startupMayProceed = true;
            events.add("startup-may-proceed");
        }

        void expect(String... expected) {
            assertEquals(List.of(expected), events);
        }
        void assertNoManifest() {
            assertNull(acknowledgedManifest);
            assertNull(recordedManifest);
            assertFalse(startupMayProceed);
        }
    }

    @Test void s01PublisherConstructionFailureDoesNotCreateSubscriber() {
        var s = new Scenario();
        s.publisherOpenFailure = new Exception("publisher construction");
        assertSame(s.publisherOpenFailure, assertThrows(Exception.class, s::run));
        s.expect("publisher-open");
        s.assertNoManifest();
    }

    @Test void s02SubscriberConstructionFailureClosesPublisher() {
        var s = new Scenario();
        s.subscriberOpenFailure = new Exception("subscriber construction");
        assertSame(s.subscriberOpenFailure, assertThrows(Exception.class, s::run));
        s.expect("publisher-open", "subscriber-open", "publisher-close");
        assertTrue(s.publisher.closed);
        s.assertNoManifest();
    }

    @Test void s03SnapshotFailureClosesBothClientsInReverseOrder() {
        var s = new Scenario();
        s.reconcileFailure = new Exception("snapshot capture");
        assertSame(s.reconcileFailure, assertThrows(Exception.class, s::run));
        s.expect("publisher-open", "subscriber-open", "reconcile", "subscriber-close", "publisher-close");
        assertTrue(s.subscriber.closed);
        assertTrue(s.publisher.closed);
        s.assertNoManifest();
    }

    @Test void s04SubscriberCleanupFailureStillClosesPublisher() {
        var s = new Scenario();
        s.subscriber.closeFailure = new Exception("subscriber cleanup");
        assertSame(s.subscriber.closeFailure, assertThrows(Exception.class, s::run));
        s.expect("publisher-open", "subscriber-open", "reconcile", "publish-attempt", "publish-ack",
                "record-manifest", "subscriber-close", "publisher-close");
        assertTrue(s.publisher.closed);
        assertFalse(s.startupMayProceed);
    }

    @Test void s05BothCleanupFailuresArePreserved() {
        var s = new Scenario();
        s.subscriber.closeFailure = new Exception("subscriber cleanup");
        s.publisher.closeFailure = new Exception("publisher cleanup");
        var failure = assertThrows(Exception.class, s::run);
        assertSame(s.subscriber.closeFailure, failure);
        assertArrayEquals(new Throwable[] {s.publisher.closeFailure}, failure.getSuppressed());
        s.expect("publisher-open", "subscriber-open", "reconcile", "publish-attempt", "publish-ack",
                "record-manifest", "subscriber-close", "publisher-close");
        assertFalse(s.startupMayProceed);
    }

    @Test void s06ReconciliationFailureRemainsPrimaryWithBothCleanupFailures() {
        var s = new Scenario();
        s.reconcileFailure = new Exception("reconciliation");
        s.subscriber.closeFailure = new Exception("subscriber cleanup");
        s.publisher.closeFailure = new Exception("publisher cleanup");
        var failure = assertThrows(Exception.class, s::run);
        assertSame(s.reconcileFailure, failure);
        assertArrayEquals(new Throwable[] {s.subscriber.closeFailure, s.publisher.closeFailure}, failure.getSuppressed());
        s.expect("publisher-open", "subscriber-open", "reconcile", "subscriber-close", "publisher-close");
        s.assertNoManifest();
    }

    @Test void s07ValidationFailurePreventsFinalManifestPublication() {
        var s = new Scenario();
        s.reconcileFailure = new IllegalStateException("retained keys do not match database");
        assertSame(s.reconcileFailure, assertThrows(Exception.class, s::run));
        s.expect("publisher-open", "subscriber-open", "reconcile", "subscriber-close", "publisher-close");
        s.assertNoManifest();
    }

    @Test void s08AcknowledgedManifestRemainsRecordedAfterFatalCleanup() {
        var s = new Scenario();
        s.publisher.closeFailure = new Exception("publisher cleanup");
        assertSame(s.publisher.closeFailure, assertThrows(Exception.class, s::run));
        s.expect("publisher-open", "subscriber-open", "reconcile", "publish-attempt", "publish-ack",
                "record-manifest", "subscriber-close", "publisher-close");
        assertSame(s.candidate, s.acknowledgedManifest);
        assertSame(s.candidate, s.recordedManifest);
        assertTrue(s.subscriber.closed);
        assertFalse(s.startupMayProceed);
    }

    @Test void s09SuccessfulReturnRequiresBothClosuresAfterManifestRecording() throws Exception {
        var s = new Scenario();
        s.run();
        s.expect("publisher-open", "subscriber-open", "reconcile", "publish-attempt", "publish-ack",
                "record-manifest", "subscriber-close", "publisher-close", "startup-may-proceed");
        assertTrue(s.publisher.closed);
        assertTrue(s.subscriber.closed);
        assertSame(s.candidate, s.recordedManifest);
        assertTrue(s.startupMayProceed);
    }

    @Test void s10UnacknowledgedPublicationIsNotRecordedAndCleanupStillOccurs() {
        var s = new Scenario();
        s.publishFailure = new Exception("publication acknowledgement missing");
        assertSame(s.publishFailure, assertThrows(Exception.class, s::run));
        s.expect("publisher-open", "subscriber-open", "reconcile", "publish-attempt", "subscriber-close", "publisher-close");
        s.assertNoManifest();
        assertTrue(s.publisher.closed);
        assertTrue(s.subscriber.closed);
    }

    @Test void s11SubscriberConstructionFailurePreservesPublisherCleanupFailure() {
        var s = new Scenario();
        s.subscriberOpenFailure = new Exception("subscriber construction");
        s.publisher.closeFailure = new Exception("publisher cleanup");
        var failure = assertThrows(Exception.class, s::run);
        assertSame(s.subscriberOpenFailure, failure);
        assertArrayEquals(new Throwable[] {s.publisher.closeFailure}, failure.getSuppressed());
        s.expect("publisher-open", "subscriber-open", "publisher-close");
        s.assertNoManifest();
    }
}
