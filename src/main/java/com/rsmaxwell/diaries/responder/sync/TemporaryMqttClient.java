package com.rsmaxwell.diaries.responder.sync;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns one disposable synchronisation client. The caller must stop using client()
 * before close(), and must disable automatic reconnect and avoid installing any
 * additional executors or reconnect machinery. Not for permanent RPC clients.
 * A cleanup failure is fatal to startup, not a signal to reuse the client.
 */
final class TemporaryMqttClient implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(TemporaryMqttClient.class);

    enum DisconnectPolicy { GRACEFUL, FORCED }
    private enum State { OPEN, CLOSING, CLOSED, FAILED }

    // All values in milliseconds; tests inject shorter positive allowances.
    record Timing(long graceful, long forced, long terminate, long escalate,
            long dispose, long controlTerminate) {
        Timing {
            if (graceful <= 0 || forced <= 0 || terminate <= 0 || escalate <= 0
                    || dispose <= 0 || controlTerminate <= 0) {
                throw new IllegalArgumentException("Lifecycle allowances must be positive");
            }
        }
    }
    static final Timing DEFAULT_TIMING = new Timing(5000, 2000, 2000, 1000, 1000, 1000);

    // Narrow test seam. All operations run on the control executor except rawClient().
    interface ClientOperations {
        boolean connected();
        boolean disconnected();
        boolean closed();
        void gracefulDisconnect(long millis) throws Exception;
        void forcedDisconnect() throws Exception;
        void dispose() throws Exception;
        default MqttAsyncClient rawClient() { throw new UnsupportedOperationException(); }
    }

    @FunctionalInterface
    interface ClientFactory {
        ClientOperations create(ScheduledThreadPoolExecutor executor) throws Exception;
    }

    /**
     * Paho 1.2.5 exposes protected comms and public state predicates on ClientComms.
     * Keep this dependency-specific adapter private. No reflection or state mutation.
     * isConnected() alone cannot distinguish disconnected from disconnecting;
     * close() can return without disposal in the latter state.
     */
    private static final class PahoClient extends MqttAsyncClient implements ClientOperations {
        PahoClient(String server, String id, ScheduledThreadPoolExecutor executor) throws MqttException {
            super(server, id, new MemoryPersistence(), null, executor);
        }
        @Override public boolean connected() { return isConnected(); }
        @Override public boolean disconnected() { return comms.isDisconnected(); }
        @Override public boolean closed() { return comms.isClosed(); }
        @Override public void gracefulDisconnect(long millis) throws MqttException {
            disconnect().waitForCompletion(millis);
        }
        @Override public void forcedDisconnect() throws MqttException {
            disconnectForcibly(0, 1000, false);
        }
        @Override public void dispose() throws MqttException { close(); }
        @Override public MqttAsyncClient rawClient() { return this; }
    }

    private final String id;
    private final DisconnectPolicy policy;
    private final Timing timing;
    private final ScheduledThreadPoolExecutor paho;
    private final ExecutorService control;
    private final ClientOperations operations;
    private final AtomicReference<State> state = new AtomicReference<>(State.OPEN);

    private TemporaryMqttClient(String id, DisconnectPolicy policy, Timing timing,
            ScheduledThreadPoolExecutor paho, ExecutorService control, ClientOperations operations) {
        this.id = id;
        this.policy = policy;
        this.timing = timing;
        this.paho = paho;
        this.control = control;
        this.operations = operations;
    }

    static TemporaryMqttClient open(String server, String id, DisconnectPolicy policy) throws Exception {
        return open(id, policy, DEFAULT_TIMING, executor -> new PahoClient(server, id, executor));
    }

    static TemporaryMqttClient open(String id, DisconnectPolicy policy, Timing timing,
            ClientFactory factory) throws Exception {
        Objects.requireNonNull(id);
        Objects.requireNonNull(policy);
        Objects.requireNonNull(timing);
        Objects.requireNonNull(factory);
        var paho = new ScheduledThreadPoolExecutor(6, threads("MQTT temporary worker: " + id));
        ExecutorService control = null;
        try {
            paho.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            paho.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
            paho.setRemoveOnCancelPolicy(true);
            control = Executors.newSingleThreadExecutor(threads("MQTT temporary control: " + id));
            var operations = Objects.requireNonNull(factory.create(paho));
            return new TemporaryMqttClient(id, policy, timing, paho, control, operations);
        } catch (Exception | Error original) {
            // No fully constructed client is available. Release all allocated executors
            // and preserve the original construction failure (including any Error).
            long start = System.nanoTime();
            var interrupts = new Interrupts();
            try {
                paho.shutdownNow();
                if (control != null) control.shutdownNow();
                long deadline = deadline(timing.escalate());
                boolean pahoDone = await(paho, deadline, interrupts);
                boolean controlDone = control == null || await(control, deadline, interrupts);
                if (!pahoDone || !controlDone || interrupts.during) {
                    original.addSuppressed(new MqttLifecycleException(id, "construction cleanup",
                            elapsed(start), pahoDone, controlDone, interrupts.failure));
                }
            } catch (RuntimeException cleanupFailure) {
                original.addSuppressed(cleanupFailure);
            } finally {
                interrupts.restore();
            }
            throw original;
        }
    }

    private static ThreadFactory threads(String prefix) {
        var next = new AtomicInteger();
        return task -> {
            var thread = new Thread(task, prefix + " #" + next.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        };
    }

    MqttAsyncClient client() {
        if (state.get() != State.OPEN) throw new IllegalStateException("Client is not open: " + id);
        return operations.rawClient();
    }

    // Package-private diagnostics/test observations, never used to establish task completion.
    boolean pahoTerminated() { return paho.isTerminated(); }
    boolean controlTerminated() { return control.isTerminated(); }

    @Override public void close() throws MqttLifecycleException {
        if (!state.compareAndSet(State.OPEN, State.CLOSING)) {
            if (state.get() == State.CLOSED) return;
            throw new MqttLifecycleException(id, "duplicate cleanup (" + state.get() + ")",
                    0, pahoTerminated(), controlTerminated(), null);
        }

        long start = System.nanoTime();
        var interrupts = new Interrupts();
        String phase = "disconnect";
        Throwable failure = null;
        Throwable gracefulFailure = null;
        boolean disposeCompleted = false;
        boolean pahoWaitAttempted = false;
        try {
            if (policy == DisconnectPolicy.GRACEFUL) {
                phase = "graceful disconnect";
                try {
                    controlCall(() -> {
                        if (operations.connected()) operations.gracefulDisconnect(timing.graceful());
                        return null;
                    }, timing.graceful());
                } catch (ExecutionException completedFailure) {
                    // The control task itself completed. A graceful token failure can
                    // still leave an asynchronous Paho task active. Only a CONNECTED
                    // state permits fallback: with automatic reconnect disabled,
                    // DisconnectBG changes state to DISCONNECTING before submission.
                    gracefulFailure = completedFailure.getCause();
                    if (!(gracefulFailure instanceof MqttException)) throw completedFailure;
                    phase = "forced fallback";
                    controlCall(() -> {
                        if (operations.connected()) operations.forcedDisconnect();
                        else if (!operations.disconnected()) {
                            throw new IllegalStateException("Graceful disconnect did not establish a safe fallback state");
                        }
                        return null;
                    }, timing.forced());
                    log.warn("Temporary MQTT client {} recovered from graceful disconnect failure", id, gracefulFailure);
                }
            } else {
                phase = "forced disconnect";
                controlCall(() -> {
                    if (operations.connected()) operations.forcedDisconnect();
                    return null;
                }, timing.forced());
            }

            phase = "Paho termination";
            pahoWaitAttempted = true;
            if (!terminatePaho(interrupts, false)) {
                throw new IllegalStateException("Executor termination not established; close prohibited");
            }
            if (interrupts.during) throw interrupts.failure;

            phase = "client disposal";
            controlCall(() -> {
                // No Paho worker or previous control operation can still access the
                // client. Confirm actual disconnected state, and verify close did
                // not take Paho's deferred-disposal path.
                if (!operations.disconnected()) {
                    throw new IllegalStateException("Client is not disconnected; close prohibited");
                }
                operations.dispose();
                if (!operations.closed()) throw new IllegalStateException("Client disposal not established");
                return null;
            }, timing.dispose());
            disposeCompleted = true;
        } catch (InterruptedException e) {
            interrupts.record(e);
            failure = e;
        } catch (ExecutionException e) {
            failure = e.getCause();
        } catch (TimeoutException | RuntimeException e) {
            failure = e;
        } finally {
            // A failed/timed-out control call may still be executing. Do not submit
            // another operation. Request cancellation of both executors and bound
            // the waits. On a normal path the Paho executor is already terminated.
            try {
                if (failure != null || !disposeCompleted) control.shutdownNow();
                else control.shutdown();
                // Paho termination already consumed its allowance if we entered
                // that phase, even when termination failed. Never wait twice.
                if (!pahoWaitAttempted) {
                    if (!terminatePaho(interrupts, true)) {
                        failure = combine(failure, new IllegalStateException("Executor termination not established; close prohibited"));
                    }
                }
                if (!await(control, deadline(timing.controlTerminate()), interrupts)) {
                    control.shutdownNow();
                    if (failure == null) phase = "control termination";
                    failure = combine(failure, new IllegalStateException("Control executor termination not established"));
                }
                if (interrupts.during) {
                    if (failure == null) phase = "interrupted cleanup";
                    if (failure != interrupts.failure) failure = combine(failure, interrupts.failure);
                }
            } catch (RuntimeException cleanupFailure) {
                failure = combine(failure, cleanupFailure);
            } finally {
                if (failure == null && disposeCompleted && pahoTerminated() && controlTerminated()) {
                    state.set(State.CLOSED);
                } else {
                    state.set(State.FAILED);
                }
                interrupts.restore();
            }
        }
        if (state.get() != State.CLOSED) {
            if (gracefulFailure != null && gracefulFailure != failure) {
                failure = combine(failure, gracefulFailure);
            }
            throw new MqttLifecycleException(id, phase, elapsed(start), pahoTerminated(),
                    controlTerminated(), failure);
        }
        log.info("Temporary MQTT client {} cleanup complete: elapsedMs={}", id, elapsed(start));
    }

    private <T> T controlCall(Callable<T> task, long millis)
            throws InterruptedException, ExecutionException, TimeoutException {
        if (Thread.interrupted()) throw new InterruptedException("Interrupted before lifecycle operation");
        long deadline = deadline(millis);
        Future<T> future = control.submit(task);
        try {
            return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException | TimeoutException e) {
            future.cancel(true); // request only; never evidence of actual completion
            throw e;
        }
    }

    private boolean terminatePaho(Interrupts interrupts, boolean cancelFirst) {
        if (cancelFirst || interrupts.during) paho.shutdownNow();
        else paho.shutdown();
        if (await(paho, deadline(timing.terminate()), interrupts)) return true;
        paho.shutdownNow();
        return await(paho, deadline(timing.escalate()), interrupts);
    }

    private static Throwable combine(Throwable first, Throwable next) {
        if (first == null) return next;
        if (next != null && first != next) first.addSuppressed(next);
        return first;
    }

    private static long deadline(long millis) {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private static boolean await(ExecutorService executor, long deadline, Interrupts interrupts) {
        for (;;) {
            try {
                return executor.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                interrupts.record(e);
                executor.shutdownNow();
                if (deadline - System.nanoTime() <= 0) return executor.isTerminated();
            }
        }
    }

    /** Clear an inherited interrupt long enough to give the second resource its
     * own bounded cleanup attempt. A new interrupt aborts unsafe progression.
     * Restore either kind of interrupt on exit. */
    private static final class Interrupts {
        private final boolean inherited = Thread.interrupted();
        private boolean during;
        private InterruptedException failure;
        void record(InterruptedException e) {
            during = true;
            if (failure == null) failure = e;
            else if (failure != e) failure.addSuppressed(e);
        }
        void restore() {
            if (inherited || during) Thread.currentThread().interrupt();
        }
    }
}
