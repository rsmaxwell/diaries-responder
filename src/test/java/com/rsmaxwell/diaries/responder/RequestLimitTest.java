package com.rsmaxwell.diaries.responder;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.diaries.responder.handlers.UploadFile;
import com.rsmaxwell.diaries.responder.utilities.ImageMetadataInspector;

/**
 * 0091-DEF (N2): the RPC request limit must let the largest upload through and stay below the
 * broker's maximum packet size, so an oversized request reaches the Responder and is refused with a
 * reason instead of being dropped.
 */
class RequestLimitTest {

	/** Mosquitto {@code max_packet_size} in Playbooks (roles/diaries/files/sync/config/mosquitto). */
	private static final long BROKER_MAX_PACKET_SIZE = 33_554_432L;

	/** Room for the JSON envelope: function, name, subdir, contentType, size, sha256. */
	private static final long ENVELOPE_ALLOWANCE = 4_096L;

	@Test
	void theLargestUploadFitsInOneRequest() {
		long base64 = 4 * ((ImageMetadataInspector.DEFAULT_MAX_BYTES + 2) / 3);
		assertEquals(27_962_028L, base64);
		assertTrue(base64 + ENVELOPE_ALLOWANCE <= UploadFile.MAX_REQUEST_BYTES);
	}

	@Test
	void theRequestLimitIsBelowTheBrokerPacketLimit() {
		assertEquals(31_457_280, UploadFile.MAX_REQUEST_BYTES);
		assertTrue(UploadFile.MAX_REQUEST_BYTES < BROKER_MAX_PACKET_SIZE);
	}

	@Test
	void theResponderAppliesTheLimit() {
		assertEquals(UploadFile.MAX_REQUEST_BYTES, Responder.messageHandler.getMaxRequestBytes());
	}
}
