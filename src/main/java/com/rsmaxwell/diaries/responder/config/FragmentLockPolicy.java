package com.rsmaxwell.diaries.responder.config;

import java.time.Duration;

public final class FragmentLockPolicy {

	private FragmentLockPolicy() {
	}

	public static final Duration DEFAULT_TTL = Duration.ofMinutes(15);

	/**
	 * Lower bound for the configured timeout (0069-FEAT). The Editor refreshes its
	 * lock at most once a minute, so a lock must survive one missed refresh.
	 */
	public static final Duration MINIMUM_TTL = Duration.ofSeconds(120);
}
