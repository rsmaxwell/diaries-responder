package com.rsmaxwell.diaries.responder;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;

import org.eclipse.paho.mqttv5.common.MqttException;
import org.junit.jupiter.api.Test;

class ResponderStartupDiagnosticsTest {
    private static String report(MqttException failure) {
        var bytes = new ByteArrayOutputStream();
        try (var err = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            Responder.reportMqttFailure(failure, "tcp://localhost:1883", 1883, err);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void connectionFailureRetainsAdviceAndSuppressedCleanupFailures() {
        var failure = new MqttException(32109, new ConnectException("test connection refused"));
        var cleanup = new IllegalStateException("Executor termination not established; close prohibited");
        cleanup.addSuppressed(new IllegalStateException("secondary cleanup failure"));
        failure.addSuppressed(cleanup);

        String output = report(failure);
        assertTrue(output.contains("Unable to connect to MQTT broker at: tcp://localhost:1883"));
        assertTrue(output.contains("Port 1883 is blocked or unavailable"));
        assertTrue(output.contains("Caused by: java.net.ConnectException: test connection refused"));
        assertTrue(output.contains("Suppressed: java.lang.IllegalStateException: Executor termination not established; close prohibited"));
        assertTrue(output.contains("Suppressed: java.lang.IllegalStateException: secondary cleanup failure"));
    }

    @Test
    void otherMqttFailureRetainsFullExceptionTree() {
        var failure = new MqttException(32109);
        failure.addSuppressed(new IllegalStateException("publisher cleanup failed"));
        String output = report(failure);
        assertTrue(output.contains("MQTT Exception occurred:"));
        assertTrue(output.contains("Suppressed: java.lang.IllegalStateException: publisher cleanup failed"));
        assertTrue(output.contains(failure.toString()));
        assertTrue(output.contains("at " + getClass().getName()
                + ".otherMqttFailureRetainsFullExceptionTree("));
    }
}
