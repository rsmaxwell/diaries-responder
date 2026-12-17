package com.rsmaxwell.diaries.responder.utilities;

import java.util.concurrent.locks.ReentrantLock;

/**
 * One lock for all work that uses the Responder's shared EntityManager.
 *
 * RPC requests are handled one at a time on the MQTT callback thread. Background
 * work (for example fragment-lock expiry, 0069-FEAT) runs on its own thread and
 * must not interleave with a request, so both run through this lock. The lock is
 * held until the work, including its after-commit publications, has finished, so
 * retained publications keep the same order as the database commits.
 */
public final class ResponderSerialisation {

	@FunctionalInterface
	public interface Work<T> {
		T run() throws Exception;
	}

	private static final ReentrantLock LOCK = new ReentrantLock(true);

	private ResponderSerialisation() {
	}

	public static <T> T run(Work<T> work) throws Exception {
		LOCK.lock();
		try {
			return work.run();
		} finally {
			LOCK.unlock();
		}
	}

	/** For tests: whether the calling thread currently holds the lock. */
	public static boolean isHeldByCurrentThread() {
		return LOCK.isHeldByCurrentThread();
	}
}
