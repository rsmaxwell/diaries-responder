package com.rsmaxwell.diaries.responder.utilities;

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

import com.rsmaxwell.mqtt.rpc.responder.MessageHandler;

public class MyMessageHandler implements MqttCallback {

	private static final Logger log = LoggerFactory.getLogger(MyMessageHandler.class);

	static final String requestTopic = "diaries/rpc/request";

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
		// 0082-DEF: no request line here; mqtt-rpc writes one summary line per request
		// (function, client, correlation, status, sizes, time) and never the payload.
		// 0069-FEAT: serialise with background work that shares the EntityManager.
		ResponderSerialisation.run(() -> {
			messageHandler.messageArrived(topic, message);
			return null;
		});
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
