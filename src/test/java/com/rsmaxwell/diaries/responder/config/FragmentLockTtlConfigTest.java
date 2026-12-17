package com.rsmaxwell.diaries.responder.config;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 0069-FEAT: the lock timeout stays configurable, with a 120-second lower bound. */
class FragmentLockTtlConfigTest {

	private static Duration ttl(String json) throws Exception {
		return new ObjectMapper().readValue(json, Config.class).getFragmentLockTtl();
	}

	@Test
	void defaultIsFifteenMinutes() throws Exception {
		assertEquals(Duration.ofMinutes(15), ttl("{}"));
		assertEquals(Duration.ofMinutes(15), ttl("{\"fragmentLockTtlSeconds\":0}"));
	}

	@Test
	void configuredValueIsUsed() throws Exception {
		assertEquals(Duration.ofSeconds(120), ttl("{\"fragmentLockTtlSeconds\":120}"));
		assertEquals(Duration.ofMinutes(30), ttl("{\"fragmentLockTtlSeconds\":1800}"));
	}

	@Test
	void valuesBelowTheMinimumAreRaised() throws Exception {
		assertEquals(FragmentLockPolicy.MINIMUM_TTL, ttl("{\"fragmentLockTtlSeconds\":1}"));
		assertEquals(FragmentLockPolicy.MINIMUM_TTL, ttl("{\"fragmentLockTtlSeconds\":119}"));
	}
}
