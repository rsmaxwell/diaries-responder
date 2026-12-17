package com.rsmaxwell.diaries.responder.utilities;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** 0069-FEAT: background lock expiry must not interleave with an RPC request. */
class ResponderSerialisationTest {

	@Test
	void backgroundWorkWaitsForARunningRequest() throws Exception {
		CountDownLatch requestStarted = new CountDownLatch(1);
		CountDownLatch finishRequest = new CountDownLatch(1);
		List<String> order = Collections.synchronizedList(new ArrayList<>());

		Thread request = new Thread(() -> {
			try {
				ResponderSerialisation.run(() -> {
					order.add("request-start");
					requestStarted.countDown();
					assertTrue(finishRequest.await(10, TimeUnit.SECONDS));
					order.add("request-end");
					return null;
				});
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		request.start();
		assertTrue(requestStarted.await(10, TimeUnit.SECONDS));

		Thread background = new Thread(() -> {
			try {
				ResponderSerialisation.run(() -> {
					assertTrue(ResponderSerialisation.isHeldByCurrentThread());
					order.add("background");
					return null;
				});
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		background.start();

		// Deterministic: wait until the background thread is parked on the lock.
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (background.getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertEquals(Thread.State.WAITING, background.getState());
		assertEquals(List.of("request-start"), order);

		finishRequest.countDown();
		request.join(10_000);
		background.join(10_000);
		assertEquals(List.of("request-start", "request-end", "background"), order);
		assertFalse(ResponderSerialisation.isHeldByCurrentThread());
	}

	@Test
	void aFailedSweepIsLoggedAndDoesNotEscape() {
		// No configuration or repository: releaseExpired fails; the scheduled run must survive.
		assertDoesNotThrow(() -> FragmentLockExpiry.sweepOnce(new DiaryContext()));
		assertFalse(ResponderSerialisation.isHeldByCurrentThread());
	}
}
