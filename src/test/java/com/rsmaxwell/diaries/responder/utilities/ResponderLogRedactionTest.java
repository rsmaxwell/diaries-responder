package com.rsmaxwell.diaries.responder.utilities;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.rsmaxwell.diaries.responder.handlers.Health;
import com.rsmaxwell.mqtt.rpc.responder.MessageHandler;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

/**
 * 0082-DEF: mqtt-rpc 0.0.10 writes one summary line per request and never the payload. The
 * Responder's own configuration must keep those summaries visible and only quieten health checks.
 */
class ResponderLogRedactionTest {

	@Test
	void healthChecksUseTheHealthCheckLogGroup() {
		assertEquals(RequestHandler.HEALTH_CHECK_GROUP, new Health().getLogGroup());
	}

	@Test
	void theHealthCheckGroupIsHeldAtWarn() throws Exception {
		Element logger = loggerElement(MessageHandler.GROUP_LOGGER_PREFIX + RequestHandler.HEALTH_CHECK_GROUP);
		assertNotNull(logger, "log4j2.xml must configure the healthCheck log group");
		assertEquals("WARN", logger.getAttribute("level"),
				"fixed at WARN, so successful checks are hidden and failed ones still appear");
	}

	@Test
	void requestSummariesAreNotHiddenByTheInterimSetting() throws Exception {
		Element logger = loggerElement("com.rsmaxwell.mqtt.rpc.responder.MessageHandler");
		assertTrue(logger == null || !"WARN".equalsIgnoreCase(logger.getAttribute("level")),
				"the D1 interim WARN floor would hide the per-request summary lines");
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
