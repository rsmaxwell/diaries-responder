package com.rsmaxwell.diaries.responder.utilities;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

/**
 * 0082-DEF: the image requests that ImageFragmentMessageHandler answers itself must leave the
 * same summary line as every other request (the library writes it; this checks it is asked to).
 */
class ImageFragmentSummaryTest {

	record Summary(String function, RequestHandler handler, Collection<String> argNames, String responseTopic,
			int status, boolean replySent) {
	}

	final ObjectMapper mapper = new ObjectMapper();
	final List<Summary> summaries = new ArrayList<>();
	final ImageFragmentMessageHandler dispatcher = new ImageFragmentMessageHandler() {
		@Override
		protected void logRequestSummary(String function, RequestHandler handler, Collection<String> argNames,
				String responseTopic, byte[] correlationData, Response response, int inBytes, int outBytes,
				long startNanos, boolean replySent) {
			summaries.add(new Summary(function, handler, List.copyOf(argNames), responseTopic,
					response.status().code(), replySent));
		}
	};
	final RequestHandler handler = new RequestHandler() {
		@Override
		public Response handleRequest(Object context, Map<String, Object> args, List<UserProperty> properties) {
			return Response.success(123L);
		}
	};
	MqttAsyncClient publisher;

	@BeforeEach
	void setup() throws Exception {
		publisher = new MqttAsyncClient("tcp://localhost:1883", "summary", new MemoryPersistence()) {
			@Override
			public IMqttToken publish(String topic, MqttMessage message) {
				return (IMqttToken) Proxy.newProxyInstance(getClass().getClassLoader(),
						new Class<?>[] { IMqttToken.class }, (p, m, a) -> null);
			}
		};
		dispatcher.setPublisherClient(publisher);
		dispatcher.setContext("context");
		dispatcher.putHandler("addImageFragment", handler);
		dispatcher.putHandler("other", handler);
	}

	@AfterEach
	void close() throws Exception {
		publisher.close();
	}

	MqttMessage request(String function, Map<String, Object> args) throws Exception {
		var message = new MqttMessage(mapper.writeValueAsBytes(Map.of("function", function, "args", args)));
		var properties = new MqttProperties();
		properties.setCorrelationData("68f2945f-rest".getBytes());
		properties.setResponseTopic("diaries/rpc/diaries-editor-1/response");
		properties.setUserProperties(List.of(new UserProperty("accessToken", "fixture")));
		message.setProperties(properties);
		return message;
	}

	@Test
	void anImageRequestWithANullImageIdIsSummarised() throws Exception {
		var args = new HashMap<String, Object>();
		args.put("imageId", null);
		args.put("id", 5);
		dispatcher.messageArrived("diaries/rpc/request", request("addImageFragment", args));

		assertEquals(1, summaries.size(), summaries.toString());
		Summary summary = summaries.get(0);
		assertEquals("addImageFragment", summary.function());
		assertSame(handler, summary.handler());
		assertTrue(summary.argNames().containsAll(List.of("imageId", "id")));
		assertEquals("diaries/rpc/diaries-editor-1/response", summary.responseTopic());
		assertEquals(200, summary.status());
		assertTrue(summary.replySent());
	}

	@Test
	void otherRequestsAreSummarisedOnceByTheLibrary() throws Exception {
		dispatcher.messageArrived("diaries/rpc/request", request("other", Map.of("id", 5)));
		assertEquals(1, summaries.size(), summaries.toString());
		assertEquals("other", summaries.get(0).function());
	}
}
