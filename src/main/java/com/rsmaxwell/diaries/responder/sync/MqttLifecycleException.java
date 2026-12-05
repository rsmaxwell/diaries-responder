package com.rsmaxwell.diaries.responder.sync;

/** A temporary client could not be safely cleaned up; startup must fail. */
final class MqttLifecycleException extends Exception {
    private static final long serialVersionUID = 1L;

    private final String clientId;
    private final String phase;
    private final long elapsedMillis;
    private final boolean pahoTerminated;
    private final boolean controlTerminated;

    MqttLifecycleException(String clientId, String phase, long elapsedMillis,
            boolean pahoTerminated, boolean controlTerminated, Throwable cause) {
        super("Temporary MQTT client " + clientId + " failed during " + phase
                + " (elapsedMs=" + elapsedMillis + ", pahoTerminated=" + pahoTerminated
                + ", controlTerminated=" + controlTerminated + ")", cause);
        this.clientId = clientId;
        this.phase = phase;
        this.elapsedMillis = elapsedMillis;
        this.pahoTerminated = pahoTerminated;
        this.controlTerminated = controlTerminated;
    }

    String clientId() { return clientId; }
    String phase() { return phase; }
    long elapsedMillis() { return elapsedMillis; }
    boolean pahoTerminated() { return pahoTerminated; }
    boolean controlTerminated() { return controlTerminated; }
}
