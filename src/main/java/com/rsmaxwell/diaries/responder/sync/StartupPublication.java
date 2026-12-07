package com.rsmaxwell.diaries.responder.sync;

import java.time.Duration;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.common.MqttMessage;

import com.rsmaxwell.mqtt.rpc.common.AcknowledgedPublisher;

/** Sequential startup publications only; never call from a Paho callback thread. */
public final class StartupPublication {
    private static final Duration ACK_TIMEOUT = Duration.ofSeconds(10);

    private StartupPublication() { }

    public static void publish(MqttAsyncClient client, String topic, byte[] payload,
            boolean retained) throws Exception {
        MqttMessage message = new MqttMessage(payload);
        message.setQos(1);
        message.setRetained(retained);
        AcknowledgedPublisher.publish(client, topic, message, ACK_TIMEOUT);
    }
}
