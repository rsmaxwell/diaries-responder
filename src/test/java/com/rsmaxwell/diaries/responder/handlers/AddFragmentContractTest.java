package com.rsmaxwell.diaries.responder.handlers;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.eclipse.paho.mqttv5.client.*;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.dto.FragmentPublishDTO;
import com.rsmaxwell.diaries.responder.model.*;
import com.rsmaxwell.diaries.responder.utilities.*;

class AddFragmentContractTest {
    // 0093-CHG: one addFragment; the Marquee, the catalogue Image and the image link are each optional.
    private static final List<Object[]> captured = new ArrayList<>();

    @Test void marqueeRequestCreatesFragmentAndMarquee() throws Exception {
        var run = run(Map.of("x", 12, "y", 13, "width", 5, "height", 50));
        var json = run.json;
        assertEquals(Set.of("id", "version", "pageId", "diaryId", "placement", "imageId", "imageLinkUrl", "year", "month", "day", "sequence", "text", "marqueeId", "lock"),
                fields(json));
        assertFalse(json.has("type"));
        assertEquals(123L, json.get("id").longValue()); assertEquals(44L, json.get("marqueeId").longValue());
        assertEquals(22L, json.get("pageId").longValue());
        assertEquals("DATED", json.get("placement").textValue());
        assertEquals(7L, json.get("diaryId").longValue());
        assertTrue(json.get("imageId").isNull()); assertTrue(json.get("imageLinkUrl").isNull());
        Marquee marquee = (Marquee) captured.get(0)[1];
        assertEquals(12d, marquee.getX()); assertEquals(13d, marquee.getY());
        assertEquals(40d, marquee.getWidth()); assertEquals(50d, marquee.getHeight());
        assertEquals(Set.of("diaries/fragments/123", "diaries/dates/1830/3/8/123",
                "diaries/marquees/44", "diaries/diaries/7/22/44"), run.retained.keySet());
        assertEquals(run.payload, run.retained.get("diaries/fragments/123"));
        assertEquals(run.payload, run.retained.get("diaries/dates/1830/3/8/123"));
        assertEquals(run.retained.get("diaries/marquees/44"), run.retained.get("diaries/diaries/7/22/44"));
    }

    @Test void requestWithoutGeometryCreatesFragmentWithImageAndLinkButNoMarquee() throws Exception {
        var run = run(Map.of("imageId", 91L, "imageLinkUrl", "https://example.invalid/a"));
        assertNull(captured.get(0)[1]);
        Fragment fragment = (Fragment) captured.get(0)[0];
        assertEquals(91L, fragment.getImageId());
        assertEquals("https://example.invalid/a", fragment.getImageLinkUrl());
        assertTrue(run.json.get("marqueeId").isNull());
        assertEquals(91L, run.json.get("imageId").longValue());
        assertEquals(Set.of("diaries/fragments/123", "diaries/dates/1830/3/8/123"), run.retained.keySet());
    }

    @Test void partialGeometryIsRefused() throws Exception {
        var failure = assertThrows(com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException.class,
                () -> run(Map.of("x", 12, "y", 13)));
        assertEquals(400, failure.getStatus().code());
        assertTrue(captured.isEmpty());
    }

    private record Run(Map<String,String> retained, com.fasterxml.jackson.databind.JsonNode json, String payload) { }

    private static Set<String> fields(com.fasterxml.jackson.databind.JsonNode json) {
        Set<String> fields = new HashSet<>(); json.fieldNames().forEachRemaining(fields::add); return fields;
    }

    private static Run run(Map<String,Object> extra) throws Exception {
        captured.clear();
        Map<String,String> retained = new HashMap<>();
        boolean[] committed = {false};
        Diary diary = new Diary(); diary.setId(7L);
        Page page = new Page(); page.setId(22L); page.setDiary(diary);
        var publisher = new MqttAsyncClient("tcp://localhost:1883", "add-fragment-contract", new MemoryPersistence()) {
            @Override public IMqttToken publish(String topic, byte[] bytes, int qos, boolean retain) {
                assertTrue(committed[0], "Publish only after persistence returns");
                assertEquals(1, qos); assertTrue(retain);
                retained.put(topic, new String(bytes, StandardCharsets.UTF_8)); return null;
            }
        };
        try {
            DiaryContext context = new DiaryContext() {
                @Override public Page inflatePage(Long id) { assertEquals(22L, id); return page; }
                @Override public FragmentCreationResult saveFragmentAndNormalise(Fragment fragment, Marquee marquee) {
                    captured.add(new Object[] {fragment, marquee});
                    if (marquee != null) { assertSame(fragment, marquee.getFragment()); assertSame(page, marquee.getPage()); }
                    assertEquals(4, fragment.getSequence().scale());
                    fragment.setId(123L); if (marquee != null) marquee.setId(44L); committed[0] = true;
                    return new FragmentCreationResult(new ResolvedFragmentState(fragment, marquee), List.of());
                }
            };
            context.setSecret(Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8)));
            context.setPublisherClient(publisher);
            var auth = List.of(new UserProperty("accessToken", Authorization.getTokenWithClaims(context.getSecret(), "access", 5,
                    java.time.temporal.ChronoUnit.MINUTES, Map.of("role", "EDITOR", "status", "ACTIVE"))));
            var args = new HashMap<String,Object>(Map.of("pageId", 22, "year", 1830, "month", 3, "day", 8,
                    "sequence", 2.125, "text", "Entry"));
            args.putAll(extra);
            var response = new AddFragment().handleRequest(context, args, auth);
            assertEquals(200, response.status().code());
            var payload = (FragmentPublishDTO) response.payload();
            return new Run(retained, new ObjectMapper().readTree(payload.toJson()), payload.toJson());
        } finally { publisher.close(); }
    }
}
