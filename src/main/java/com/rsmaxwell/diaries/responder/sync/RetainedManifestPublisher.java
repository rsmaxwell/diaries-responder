package com.rsmaxwell.diaries.responder.sync;

import java.util.Objects;

/** Serialises normal-operation canonical publications and their manifest updates.
 * The supplied transport must return only after a successful broker acknowledgement.
 * Startup reconciliation deliberately does not use this class.
 */
final class RetainedManifestPublisher {
    @FunctionalInterface
    interface AcknowledgedPublication {
        void publish(String topic, byte[] payload) throws Exception;
    }

    private final RetainedManifest manifest;
    private final AcknowledgedPublication transport;
    private boolean recoveryRequired;

    RetainedManifestPublisher(RetainedManifest manifest, AcknowledgedPublication transport) {
        this.manifest = Objects.requireNonNull(manifest, "Startup manifest required");
        this.transport = Objects.requireNonNull(transport);
    }

    synchronized void publish(String topic, byte[] payload) throws Exception {
        if (!RetainedManifest.isCanonicalTopic(topic)) {
            throw new IllegalArgumentException("Not a canonical retained topic: " + topic);
        }
        Objects.requireNonNull(payload);
        if (recoveryRequired) {
            throw new IllegalStateException("Retained publication state uncertain; Responder startup reconciliation required");
        }
        try {
            transport.publish(topic, payload);
            if (manifest.recordPublication(topic, payload.length == 0)) {
                transport.publish(RetainedManifest.TOPIC, manifest.payload());
            }
        } catch (Exception failure) {
            // A timed-out publish may have reached the broker. Do not continue to
            // advertise counts that may no longer describe the retained tree.
            recoveryRequired = true;
            try {
                transport.publish(RetainedManifest.TOPIC, new byte[0]);
            } catch (Exception invalidationFailure) {
                if (invalidationFailure != failure) failure.addSuppressed(invalidationFailure);
            }
            throw new IllegalStateException(
                    "Retained publication failed; Responder startup reconciliation required", failure);
        }
    }
}
