package com.rsmaxwell.diaries.responder.sync;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttClientPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;

/** The normal Responder publishing connection, backed by the reconciled manifest.
 * RPC replies and noncanonical publications retain their existing behaviour.
 */
public final class ManifestPublisherClient extends MqttAsyncClient {
    private static final long ACK_TIMEOUT_MILLIS = 10_000;
    private final RetainedManifestPublisher retainedPublisher;

    public ManifestPublisherClient(String server, String clientId, MqttClientPersistence persistence,
            RetainedManifest manifest) throws MqttException {
        super(server, clientId, persistence);
        retainedPublisher = new RetainedManifestPublisher(manifest,
                (topic, payload) -> publishAcknowledged(this, topic, payload));
    }

    public void publishCanonicalRetained(String topic, byte[] payload) throws Exception {
        retainedPublisher.publish(topic, payload);
    }

    /** Raw acknowledged QoS-1 retained publication, without manifest recursion. */
    public static void publishAcknowledged(MqttAsyncClient client, String topic, byte[] payload) throws Exception {
        var delivery = client.publish(topic, payload, 1, true);
        delivery.waitForCompletion(ACK_TIMEOUT_MILLIS);
        var reasons = delivery.getReasonCodes();
        if (reasons != null) for (int reason : reasons) {
            if (reason >= 128) {
                throw new IllegalStateException("Retained publication rejected by broker: " + topic + " (" + reason + ")");
            }
        }
    }
}
