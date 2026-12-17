package com.rsmaxwell.diaries.responder.utilities;

import java.util.regex.Pattern;

import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.MqttSubscription;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.mqtt.rpc.responder.MessageHandler;

public class MyMessageHandler implements MqttCallback {

	private static final Logger log = LoggerFactory.getLogger(MyMessageHandler.class);

	static final String requestTopic = "diaries/rpc/request";

	static final String HEALTH_FUNCTION = "health";

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final Pattern SAFE_FUNCTION_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");

	private MessageHandler messageHandler;

	public MyMessageHandler(MessageHandler messageHandler) {
		this.messageHandler = messageHandler;
	}

	@Override
	public void disconnected(MqttDisconnectResponse disconnectResponse) {
		messageHandler.disconnected(disconnectResponse);
	}

	@Override
	public void mqttErrorOccurred(MqttException exception) {
		messageHandler.mqttErrorOccurred(exception);
	}

	@Override
	public void messageArrived(String topic, MqttMessage message) throws Exception {
		// 0082-DEF: never log the payload; it holds passwords (signin, register). Log the
		// function name and size only; health checks (every 10 s) only at DEBUG.
		byte[] payload = message.getPayload();
		String function = functionName(payload);
		if (HEALTH_FUNCTION.equals(function)) {
			log.debug(describe(topic, function, payload));
		} else {
			log.info(describe(topic, function, payload));
		}
		// 0069-FEAT: serialise with background work that shares the EntityManager.
		ResponderSerialisation.run(() -> {
			messageHandler.messageArrived(topic, message);
			return null;
		});
	}

	/**
	 * 0082-DEF: the RPC function name from a request payload, for logging. Returns "?" when the
	 * payload is not JSON, has no textual "function", or the name is not a plain identifier
	 * (so nothing from the payload but a safe name can reach the log).
	 */
	static String functionName(byte[] payload) {
		if (payload == null || payload.length == 0) {
			return "?";
		}
		try {
			JsonNode function = MAPPER.readTree(payload).get("function");
			if (function == null || !function.isTextual()) {
				return "?";
			}
			String name = function.asText();
			return SAFE_FUNCTION_NAME.matcher(name).matches() ? name : "?";
		} catch (Exception e) {
			return "?";
		}
	}

	/** 0082-DEF: the log line for a received request: topic, function name and size only. */
	static String describe(String topic, String function, byte[] payload) {
		int size = payload == null ? 0 : payload.length;
		return String.format("Request received on topic '%s': function=%s (%d bytes)", topic, function, size);
	}

	@Override
	public void deliveryComplete(IMqttToken token) {
		messageHandler.deliveryComplete(token);
	}

	@Override
	public void connectComplete(boolean reconnect, String serverURI) {

		try {
			if (reconnect) {
				log.info(String.format("Reconnected, re-subscribing to: '%s'", requestTopic));
			} else {
				log.info(String.format("Connected, subscribing to: '%s'", requestTopic));
			}

			int qos = 1;
			MqttSubscription subscription = new MqttSubscription(requestTopic, qos);

			MqttAsyncClient listenerClient = messageHandler.getListenerClient();
			listenerClient.subscribe(subscription);

		} catch (MqttException e) {
			log.error("Unhandled exception while handling request", e);
		}

		messageHandler.connectComplete(reconnect, serverURI);
	}

	@Override
	public void authPacketArrived(int reasonCode, MqttProperties properties) {
		messageHandler.authPacketArrived(reasonCode, properties);
	}

}
