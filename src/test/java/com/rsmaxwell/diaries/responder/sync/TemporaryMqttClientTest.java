package com.rsmaxwell.diaries.responder.sync;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.paho.mqttv5.common.MqttException;
import org.junit.jupiter.api.Test;

import com.rsmaxwell.diaries.responder.sync.TemporaryMqttClient.DisconnectPolicy;
import com.rsmaxwell.diaries.responder.sync.TemporaryMqttClient.Timing;

class TemporaryMqttClientTest {
    // Generous task deadlines for ordinary paths, short termination budgets for
    // deliberately held workers. No timing assumption about a particular interleave.
    private static final Timing NORMAL = new Timing(2000, 2000, 2000, 1000, 2000, 1000);
    private static final Timing SHORT_DISCONNECT = new Timing(300, 300, 200, 200, 300, 200);
    private static final Timing SHORT_TERMINATION = new Timing(2000, 2000, 200, 300, 2000, 1000);

    private enum Connection { CONNECTED, DISCONNECTED, CONNECTING, DISCONNECTING, CLOSED }

    @FunctionalInterface
    private interface Operation { void run() throws Exception; }

    private static final class Fake implements TemporaryMqttClient.ClientOperations {
        volatile Connection connection = Connection.CONNECTED;
        final AtomicInteger gracefulCalls = new AtomicInteger();
        final AtomicInteger forcedCalls = new AtomicInteger();
        final AtomicInteger disposeCalls = new AtomicInteger();
        final CountDownLatch disconnected = new CountDownLatch(1);
        final AtomicReference<Thread> controlThread = new AtomicReference<>();
        ScheduledThreadPoolExecutor paho;
        Operation graceful = this::disconnect;
        Operation forced = this::disconnect;
        Operation close = () -> connection = Connection.CLOSED;

        private void onControlThread() {
            var current = Thread.currentThread();
            controlThread.compareAndSet(null, current);
            assertSame(controlThread.get(), current, "All lifecycle operations must be serialised");
        }
        private void disconnect() {
            connection = Connection.DISCONNECTED;
            disconnected.countDown();
        }
        @Override public boolean connected() { onControlThread(); return connection == Connection.CONNECTED; }
        @Override public boolean disconnected() { onControlThread(); return connection == Connection.DISCONNECTED; }
        @Override public boolean closed() { onControlThread(); return connection == Connection.CLOSED; }
        @Override public void gracefulDisconnect(long millis) throws Exception {
            onControlThread(); gracefulCalls.incrementAndGet(); graceful.run();
        }
        @Override public void forcedDisconnect() throws Exception {
            onControlThread(); forcedCalls.incrementAndGet(); forced.run();
        }
        @Override public void dispose() throws Exception {
            onControlThread();
            assertTrue(paho.isTerminated(), "Unsafe disposal before actual Paho termination");
            disposeCalls.incrementAndGet();
            close.run();
        }
        TemporaryMqttClient open(DisconnectPolicy policy, Timing timing) throws Exception {
            return TemporaryMqttClient.open("unit-" + System.identityHashCode(this), policy, timing, pool -> {
                paho = pool;
                return this;
            });
        }
    }

    /** A controlled task that can either honour or ignore interruption. */
    private static final class Held implements AutoCloseable {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final CountDownLatch exited = new CountDownLatch(1);
        final CountDownLatch interrupted = new CountDownLatch(1);
        final boolean ignoreInterrupt;
        Held(boolean ignoreInterrupt) { this.ignoreInterrupt = ignoreInterrupt; }
        void run() {
            entered.countDown();
            try {
                for (;;) {
                    try {
                        released.await();
                        return;
                    } catch (InterruptedException e) {
                        interrupted.countDown();
                        if (!ignoreInterrupt) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
            } finally {
                exited.countDown();
            }
        }
        @Override public void close() { released.countDown(); }
    }

    private static void reached(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(5, TimeUnit.SECONDS), "Expected task milestone was not reached");
    }
    private static void terminated(TemporaryMqttClient resource, Fake fake) {
        assertTrue(resource.pahoTerminated());
        assertTrue(resource.controlTerminated());
        assertEquals(Connection.CLOSED, fake.connection);
        assertEquals(1, fake.disposeCalls.get());
    }
    private static void stopTestPool(ExecutorService pool) throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Test executor leaked");
    }

    // Guard deliberately held tasks with a test-side deadline. If the production
    // helper regresses and blocks, release the held task before stopping the caller.
    private static MqttLifecycleException boundedFailure(TemporaryMqttClient resource, Held held)
            throws Exception {
        var caller = Executors.newSingleThreadExecutor();
        boolean completed = false;
        try {
            var result = caller.submit(() -> assertThrows(MqttLifecycleException.class, resource::close));
            var failure = result.get(5, TimeUnit.SECONDS);
            completed = true;
            return failure;
        } finally {
            if (!completed) held.close();
            stopTestPool(caller);
        }
    }

    private static void boundedSuccess(TemporaryMqttClient resource, Held held) throws Exception {
        var caller = Executors.newSingleThreadExecutor();
        boolean completed = false;
        try {
            caller.submit(() -> { resource.close(); return null; }).get(5, TimeUnit.SECONDS);
            completed = true;
        } finally {
            if (!completed) held.close();
            stopTestPool(caller);
        }
    }

    @Test void u01ConstructionEstablishesDedicatedOwnership() throws Exception {
        var first = new Fake();
        var second = new Fake();
        try (var a = first.open(DisconnectPolicy.FORCED, NORMAL);
             var b = second.open(DisconnectPolicy.FORCED, NORMAL)) {
            assertNotSame(first.paho, second.paho);
            assertEquals(6, first.paho.getCorePoolSize());
            assertFalse(first.paho.getExecuteExistingDelayedTasksAfterShutdownPolicy());
            assertFalse(first.paho.getContinueExistingPeriodicTasksAfterShutdownPolicy());
            assertTrue(first.paho.getRemoveOnCancelPolicy());
            assertFalse(a.pahoTerminated());
            assertFalse(b.controlTerminated());
        }
        assertTrue(first.paho.isTerminated());
        assertTrue(second.paho.isTerminated());
        assertNotSame(first.controlThread.get(), second.controlThread.get());
    }

    @Test void u02ConstructorFailureReleasesAllocatedExecutorAndPreservesCause() throws Exception {
        var pool = new AtomicReference<ScheduledThreadPoolExecutor>();
        var original = new IllegalArgumentException("synthetic construction failure");
        try (var held = new Held(false)) {
            var thrown = assertThrows(IllegalArgumentException.class, () ->
                TemporaryMqttClient.open("construction", DisconnectPolicy.FORCED, NORMAL, executor -> {
                    pool.set(executor);
                    executor.execute(held::run);
                    reached(held.entered);
                    throw original;
                }));
            assertSame(original, thrown);
            assertTrue(pool.get().isTerminated());
            reached(held.exited);
        } finally {
            if (pool.get() != null) stopTestPool(pool.get());
        }
    }

    @Test void u03NeverConnectedClientIsSafelyDisposed() throws Exception {
        var fake = new Fake();
        fake.connection = Connection.DISCONNECTED;
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        resource.close();
        terminated(resource, fake);
        assertEquals(0, fake.forcedCalls.get());
        assertEquals(0, fake.gracefulCalls.get());
    }

    // Uses the actual Paho library, but never calls connect or requires a broker.
    @Test void u03bRealPahoUnconnectedClientClosesWithoutNetwork() throws Exception {
        var resource = TemporaryMqttClient.open("tcp://127.0.0.1:1883",
                "0067-unconnected-" + java.util.UUID.randomUUID(), DisconnectPolicy.FORCED);
        try (resource) {
            assertFalse(resource.client().isConnected());
        }
        assertTrue(resource.pahoTerminated());
        assertTrue(resource.controlTerminated());
        resource.close();
    }

    @Test void u04ForcedDisconnectTerminatesWorkersBeforeDisposal() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        try (var held = new Held(false)) {
            fake.paho.execute(held::run);
            reached(held.entered);
            fake.forced = () -> { fake.disconnect(); held.close(); };
            resource.close();
            terminated(resource, fake);
            reached(held.exited);
            assertEquals(1, fake.forcedCalls.get());
            assertEquals(0, fake.gracefulCalls.get());
        } finally { stopTestPool(fake.paho); }
    }

    @Test void u05GracefulDisconnectTerminatesWorkersBeforeDisposal() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.GRACEFUL, NORMAL);
        try (var held = new Held(false)) {
            fake.paho.execute(held::run);
            reached(held.entered);
            fake.graceful = () -> { fake.disconnect(); held.close(); };
            resource.close();
            terminated(resource, fake);
            reached(held.exited);
            assertEquals(1, fake.gracefulCalls.get());
            assertEquals(0, fake.forcedCalls.get());
        } finally { stopTestPool(fake.paho); }
    }

    @Test void u06DefinitiveGracefulFailureAllowsForcedFallbackIfStillConnected() throws Exception {
        var fake = new Fake();
        fake.graceful = () -> { throw new MqttException(32109); };
        var resource = fake.open(DisconnectPolicy.GRACEFUL, NORMAL);
        resource.close();
        terminated(resource, fake);
        assertEquals(1, fake.gracefulCalls.get());
        assertEquals(1, fake.forcedCalls.get());
    }

    @Test void u06bGracefulTokenFailureWhileDisconnectingDoesNotForceOrClose() throws Exception {
        var fake = new Fake();
        var original = new MqttException(32109);
        fake.graceful = () -> { fake.connection = Connection.DISCONNECTING; throw original; };
        var resource = fake.open(DisconnectPolicy.GRACEFUL, NORMAL);
        var failure = assertThrows(MqttLifecycleException.class, resource::close);
        assertEquals("forced fallback", failure.phase());
        assertEquals(0, fake.forcedCalls.get());
        assertEquals(0, fake.disposeCalls.get());
        assertTrue(failure.pahoTerminated());
        assertTrue(failure.controlTerminated());
        assertTrue(java.util.Arrays.asList(failure.getCause().getSuppressed()).contains(original));
    }

    @Test void u06cForcedFallbackFailurePreservesBothExceptions() throws Exception {
        var fake = new Fake();
        var graceful = new MqttException(32109);
        var forced = new IllegalStateException("forced fallback failed");
        fake.graceful = () -> { throw graceful; };
        fake.forced = () -> { throw forced; };
        var resource = fake.open(DisconnectPolicy.GRACEFUL, NORMAL);
        var failure = assertThrows(MqttLifecycleException.class, resource::close);
        assertSame(forced, failure.getCause());
        assertTrue(java.util.Arrays.asList(forced.getSuppressed()).contains(graceful));
        assertEquals(0, fake.disposeCalls.get());
    }

    @Test void u07BlockingGracefulDisconnectCannotTriggerCompetingFallbackOrClose() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.GRACEFUL, SHORT_DISCONNECT);
        try (var held = new Held(true)) {
            fake.graceful = held::run;
            var failure = boundedFailure(resource, held);
            reached(held.entered);
            reached(held.interrupted);
            assertEquals("graceful disconnect", failure.phase());
            assertInstanceOf(TimeoutException.class, failure.getCause());
            assertFalse(failure.controlTerminated());
            assertTrue(failure.pahoTerminated());
            assertEquals(0, fake.forcedCalls.get());
            assertEquals(0, fake.disposeCalls.get());
        } finally { stopTestPool(fake.paho); }
        assertTrue(fake.controlThread.get() != null);
        fake.controlThread.get().join(5000);
        assertFalse(fake.controlThread.get().isAlive());
    }

    @Test void u07bBlockingForcedDisconnectCannotTriggerClose() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, SHORT_DISCONNECT);
        try (var held = new Held(true)) {
            fake.forced = held::run;
            var failure = boundedFailure(resource, held);
            reached(held.entered);
            reached(held.interrupted);
            assertEquals("forced disconnect", failure.phase());
            assertFalse(failure.controlTerminated());
            assertEquals(1, fake.forcedCalls.get());
            assertEquals(0, fake.disposeCalls.get());
        } finally { stopTestPool(fake.paho); }
        fake.controlThread.get().join(5000);
        assertFalse(fake.controlThread.get().isAlive());
    }

    @Test void u08DelayedWorkerMustActuallyExitBeforeDisposal() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        var caller = Executors.newSingleThreadExecutor();
        try (var held = new Held(false)) {
            fake.paho.execute(held::run);
            reached(held.entered);
            Future<?> result = caller.submit(() -> { resource.close(); return null; });
            reached(fake.disconnected);
            assertFalse(result.isDone());
            assertEquals(0, fake.disposeCalls.get());
            held.close();
            result.get(5, TimeUnit.SECONDS);
            terminated(resource, fake);
        } finally { stopTestPool(caller); stopTestPool(fake.paho); }
    }

    @Test void u09InitialTerminationBudgetTriggersCancellationEscalation() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, SHORT_TERMINATION);
        try (var held = new Held(false)) {
            fake.paho.execute(held::run);
            reached(held.entered);
            boundedSuccess(resource, held);
            reached(held.interrupted);
            reached(held.exited);
            terminated(resource, fake);
        } finally { stopTestPool(fake.paho); }
    }

    @Test void u10WorkerIgnoringCancellationProhibitsDisposal() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, SHORT_TERMINATION);
        try (var held = new Held(true)) {
            fake.paho.execute(held::run);
            reached(held.entered);
            var failure = boundedFailure(resource, held);
            reached(held.interrupted);
            assertEquals("Paho termination", failure.phase());
            assertFalse(failure.pahoTerminated());
            assertTrue(failure.controlTerminated());
            assertEquals(0, fake.disposeCalls.get());
            assertThrows(MqttLifecycleException.class, resource::close);
            assertEquals(1, fake.forcedCalls.get());
        } finally { stopTestPool(fake.paho); }
    }

    @Test void u11InterruptDuringCleanupIsPreservedAndPreventsDisposal() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        var caller = Executors.newSingleThreadExecutor();
        var thread = new AtomicReference<Thread>();
        try (var held = new Held(false)) {
            fake.forced = held::run;
            Future<Boolean> result = caller.submit(() -> {
                thread.set(Thread.currentThread());
                var failure = assertThrows(MqttLifecycleException.class, resource::close);
                assertInstanceOf(InterruptedException.class, failure.getCause());
                return Thread.currentThread().isInterrupted();
            });
            reached(held.entered);
            thread.get().interrupt();
            assertTrue(result.get(5, TimeUnit.SECONDS));
            reached(held.exited);
            assertEquals(0, fake.disposeCalls.get());
            assertTrue(resource.controlTerminated());
        } finally { stopTestPool(caller); stopTestPool(fake.paho); }
    }

    @Test void u11bInheritedInterruptAllowsIndependentCleanupAndIsRestored() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        Thread.currentThread().interrupt();
        try {
            resource.close();
            assertTrue(Thread.currentThread().isInterrupted());
            terminated(resource, fake);
        } finally { Thread.interrupted(); }
    }

    @Test void u12BlockingDisposalIsFatalAndCannotBeRetried() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, SHORT_DISCONNECT);
        try (var held = new Held(true)) {
            fake.close = held::run;
            var failure = boundedFailure(resource, held);
            reached(held.entered);
            reached(held.interrupted);
            assertEquals("client disposal", failure.phase());
            assertTrue(failure.pahoTerminated());
            assertFalse(failure.controlTerminated());
            assertThrows(MqttLifecycleException.class, resource::close);
            assertEquals(1, fake.disposeCalls.get());
        } finally { stopTestPool(fake.paho); }
        fake.controlThread.get().join(5000);
        assertFalse(fake.controlThread.get().isAlive());
    }

    @Test void u12bDeferredDisposalIsNotReportedAsSuccess() throws Exception {
        var fake = new Fake();
        fake.close = () -> {}; // close returned but did not establish CLOSED
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        var failure = assertThrows(MqttLifecycleException.class, resource::close);
        assertEquals("client disposal", failure.phase());
        assertTrue(failure.pahoTerminated());
        assertTrue(failure.controlTerminated());
        assertEquals(1, fake.disposeCalls.get());
    }

    @Test void u12cPartiallyConnectedStateProhibitsDisposalEvenAfterWorkersTerminate() throws Exception {
        var fake = new Fake();
        fake.connection = Connection.CONNECTING;
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        var failure = assertThrows(MqttLifecycleException.class, resource::close);
        assertTrue(failure.pahoTerminated());
        assertTrue(failure.controlTerminated());
        assertEquals(0, fake.forcedCalls.get());
        assertEquals(0, fake.disposeCalls.get());
    }

    @Test void u13RepeatedCloseAfterSuccessDoesNotRepeatOperations() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        resource.close();
        resource.close();
        terminated(resource, fake);
        assertEquals(1, fake.forcedCalls.get());
    }

    @Test void u13bConcurrentCloseIsRejectedWithoutCompetingOperations() throws Exception {
        var fake = new Fake();
        var resource = fake.open(DisconnectPolicy.FORCED, NORMAL);
        var caller = Executors.newSingleThreadExecutor();
        try (var held = new Held(false)) {
            fake.forced = () -> { held.run(); fake.disconnect(); };
            var result = caller.submit(() -> { resource.close(); return null; });
            reached(held.entered);
            assertThrows(MqttLifecycleException.class, resource::close);
            assertEquals(1, fake.forcedCalls.get());
            assertEquals(0, fake.disposeCalls.get());
            held.close();
            result.get(5, TimeUnit.SECONDS);
            terminated(resource, fake);
        } finally { stopTestPool(caller); stopTestPool(fake.paho); }
    }
}
