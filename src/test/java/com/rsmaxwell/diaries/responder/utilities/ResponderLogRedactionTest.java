package com.rsmaxwell.diaries.responder.utilities;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * 0082-DEF (interim): no password or token from an RPC request may reach the Responder log.
 */
class ResponderLogRedactionTest {

	private static final String TOPIC = "diaries/rpc/request";
	private static final String CANARY = "CANARY-0082-secret";

	private static byte[] bytes(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	@Test
	void signinLogLineHasTheFunctionButNotThePassword() {
		byte[] payload = bytes("{\"function\":\"signin\",\"args\":{\"username\":\"u\",\"password\":\"" + CANARY
				+ "\",\"sessionId\":\"s\"}}");
		String line = MyMessageHandler.describe(TOPIC, MyMessageHandler.functionName(payload), payload);
		assertFalse(line.contains(CANARY), line);
		assertFalse(line.contains("password"), line);
		assertTrue(line.contains("function=signin"), line);
		assertTrue(line.contains("(" + payload.length + " bytes)"), line);
	}

	@Test
	void registerAndRefreshTokenRequestsDoNotLeakTheirSecrets() {
		for (String json : new String[] {
				"{\"function\":\"register\",\"args\":{\"username\":\"u\",\"password\":\"" + CANARY + "\"}}",
				"{\"function\":\"refreshToken\",\"args\":{\"refreshToken\":\"" + CANARY + "\"}}" }) {
			byte[] payload = bytes(json);
			String line = MyMessageHandler.describe(TOPIC, MyMessageHandler.functionName(payload), payload);
			assertFalse(line.contains(CANARY), line);
		}
	}

	@Test
	void onlyAPlainFunctionNameCanReachTheLog() {
		assertEquals("health", MyMessageHandler.functionName(bytes("{\"function\":\"health\",\"args\":{}}")));
		assertEquals("?", MyMessageHandler.functionName(bytes("{\"function\":\"" + CANARY + " x\"}")));
		assertEquals("?", MyMessageHandler.functionName(bytes("{\"function\":\"a\\nb\"}")));
		assertEquals("?", MyMessageHandler.functionName(bytes("{\"function\":42}")));
		assertEquals("?", MyMessageHandler.functionName(bytes("{\"args\":{}}")));
		assertEquals("?", MyMessageHandler.functionName(bytes("password=" + CANARY)));
		assertEquals("?", MyMessageHandler.functionName(new byte[0]));
		assertEquals("?", MyMessageHandler.functionName(null));
	}

	@Test
	void theMqttRpcResponderMessageHandlerIsHeldAtWarn() throws Exception {
		Element logger = loggerElement("com.rsmaxwell.mqtt.rpc.responder.MessageHandler");
		assertNotNull(logger, "log4j2.xml must configure the mqtt-rpc responder MessageHandler logger");
		assertEquals("WARN", logger.getAttribute("level"),
				"fixed at WARN, not taken from an environment variable, so DEBUG cannot re-enable payload logging");
	}

	private static Element loggerElement(String name) throws Exception {
		try (InputStream in = ResponderLogRedactionTest.class.getResourceAsStream("/log4j2.xml")) {
			assertNotNull(in, "log4j2.xml on the classpath");
			Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
			NodeList loggers = doc.getElementsByTagName("Logger");
			for (int i = 0; i < loggers.getLength(); i++) {
				Element e = (Element) loggers.item(i);
				if (name.equals(e.getAttribute("name"))) {
					return e;
				}
			}
			return null;
		}
	}
}
