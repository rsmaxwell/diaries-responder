package com.rsmaxwell.diaries.responder.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.MqttSubscription;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.rsmaxwell.diaries.responder.config.Config;
import com.rsmaxwell.diaries.responder.config.User;
import com.rsmaxwell.diaries.responder.dto.ImagePublishDTO;
import com.rsmaxwell.diaries.responder.dto.Publisher;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.mqtt.rpc.common.Adapter;

/** Reconciles the retained tree: run ONLY against a fresh disposable broker. */
@EnabledIfEnvironmentVariable(named = "DIARIES_IMAGE_MQTT_TEST_URL", matches = ".+")
class RetainedManifestPublicationMqttIntegrationTest {
    private static final byte[] DATA = "{\"id\":1}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] DELETE = new byte[0];

    @Test
    @Timeout(value = 2, unit = TimeUnit.MINUTES)
    void normalPublisherMaintainsManifestFromStartupThroughAdditionsUpdatesAndDeletions() throws Exception {
        String url = System.getenv("DIARIES_IMAGE_MQTT_TEST_URL");
        assertTrue(url.matches("tcp://127\\.0\\.0\\.1:[0-9]+"));
        Config config = new Config();
        config.setNormaliseOnStartup(false);
        User user = new User();
        user.setUsername("diaries-responder");
        user.setPassword("phase4-fixture");
        DiaryContext context = new DiaryContext() {
            @Override public Map<String,String> loadFromDatabase() {
                return Map.of("diaries/diaries/1", "{\"id\":1}");
            }
        };
        new Synchronise().perform(config, context, url, user);
        assertManifest(url, 1, 0, 0, 0, 0);

        var client = new ManifestPublisherClient(url, "manifest-live-" + UUID.randomUUID(),
                new MemoryPersistence(), context.getRetainedManifest());
        try {
            client.connect(options()).waitForCompletion(10_000);
            Publisher publisher = new Publisher();
            publisher.publish(client, "diaries/diaries/2", DATA);
            publisher.publish(client, "diaries/pages/10", DATA);
            publisher.publish(client, "diaries/fragments/20", DATA);
            publisher.publish(client, "diaries/marquees/30", DATA);
            // Same acknowledged helper as UploadFile.
            Publisher.publishAndAwait(client, "diaries/images/60", DATA);
            assertManifest(url, 2, 1, 1, 1, 1);

            publisher.publish(client, "diaries/diaries/1", "{\"id\":1,\"version\":2}".getBytes(StandardCharsets.UTF_8));
            publisher.publish(client, "diaries/diaries/1/10", DATA); // noncanonical
            Publisher.publishAndAwait(client, "diaries/images/60", DATA);
            assertManifest(url, 2, 1, 1, 1, 1);

            // Actual acknowledged image tombstone path used by DeleteImage.
            ImagePublishDTO.builder().id(60L).build().removeAndAwait(client);
            publisher.publish(client, "diaries/marquees/30", DELETE);
            publisher.publish(client, "diaries/fragments/20", DELETE);
            publisher.publish(client, "diaries/pages/10", DELETE);
            publisher.publish(client, "diaries/diaries/2", DELETE);
            publisher.publish(client, "diaries/diaries/2", DELETE); // duplicate tombstone
            assertManifest(url, 1, 0, 0, 0, 0);
            assertEquals(Map.of("diaries", 1, "pages", 0, "fragments", 0,
                    "marquees", 0, "images", 0), context.getRetainedManifest().counts());
        } finally {
            close(client);
        }
    }

    private static void assertManifest(String url, int diaries, int pages, int fragments,
            int marquees, int images) throws Exception {
        String expected = String.format("{\"schemaVersion\":1,\"counts\":{\"diaries\":%d,"
                + "\"pages\":%d,\"fragments\":%d,\"marquees\":%d,\"images\":%d}}",
                diaries, pages, fragments, marquees, images);
        var client = new MqttAsyncClient(url, "manifest-check-" + UUID.randomUUID(), new MemoryPersistence());
        try {
            var received = new CountDownLatch(1);
            var payload = new AtomicReference<String>();
            client.setCallback(new Adapter() {
                @Override public void messageArrived(String topic, MqttMessage message) {
                    if (RetainedManifest.TOPIC.equals(topic) && message.isRetained()) {
                        payload.set(new String(message.getPayload(), StandardCharsets.UTF_8));
                        received.countDown();
                    }
                }
            });
            client.connect(options()).waitForCompletion(10_000);
            client.subscribe(new MqttSubscription(RetainedManifest.TOPIC, 1)).waitForCompletion(10_000);
            assertTrue(received.await(10, TimeUnit.SECONDS), "Missing retained manifest");
            assertEquals(expected, payload.get());
        } finally {
            close(client);
        }
    }

    private static MqttConnectionOptions options() {
        var options = new MqttConnectionOptions();
        options.setCleanStart(true);
        options.setUserName("diaries-responder");
        options.setPassword("phase4-fixture".getBytes(StandardCharsets.UTF_8));
        return options;
    }

    private static void close(MqttAsyncClient client) throws Exception {
        try {
            if (client.isConnected()) client.disconnect().waitForCompletion(10_000);
        } finally {
            client.close();
        }
    }
}
