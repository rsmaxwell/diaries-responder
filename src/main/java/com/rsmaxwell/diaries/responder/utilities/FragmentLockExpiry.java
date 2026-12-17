package com.rsmaxwell.diaries.responder.utilities;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.dto.FragmentDBDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.LockInfo;
import com.rsmaxwell.diaries.responder.repository.FragmentRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

/**
 * Server-side expiry of fragment locks (0069-FEAT).
 *
 * A lock whose timestamp is older than the configured timeout
 * ({@code fragmentLockTtlSeconds}) is released and the fragment is republished
 * unlocked. The Editor refreshes its lock (by calling lockFragment again) only
 * while the user is typing, so a lock lapses one timeout after the last input.
 * This runs at start-up and every {@link #SWEEP_INTERVAL} while the Responder runs.
 */
public final class FragmentLockExpiry {

	private static final Logger log = LoggerFactory.getLogger(FragmentLockExpiry.class);

	public static final Duration SWEEP_INTERVAL = Duration.ofSeconds(60);

	private FragmentLockExpiry() {
	}

	/**
	 * Release every lock older than the timeout at {@code now}. Call with the
	 * {@link ResponderSerialisation} lock held. Publishes only after the commit.
	 *
	 * @return the number of locks released
	 */
	public static int releaseExpired(DiaryContext context, Instant now) throws Exception {

		FragmentRepository fragmentRepository = context.getFragmentRepository();
		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();

		Instant olderThan = now.minus(context.getConfig().getFragmentLockTtl());
		List<ResolvedFragmentState> released = new ArrayList<>();

		try {
			tx.begin();

			for (FragmentDBDTO fragmentDTO : fragmentRepository.findStaleLocks(olderThan)) {

				Fragment fragment = context.inflateFragment(fragmentDTO);
				LockInfo lock = fragment.getLock();

				log.info("FragmentLockExpiry: releasing expired lock on fragment id={}, lockUserId={}, lockSessionId={}, lockTimeStamp={}",
						fragment.getId(),
						lock == null ? null : lock.lockUserId(),
						lock == null ? null : lock.lockSessionId(),
						lock == null ? null : lock.lockTimeStamp());

				released.add(FragmentLocking.clearLockInCurrentTransaction(context, fragment));
			}

			tx.commit();

		} catch (Exception e) {
			if (tx.isActive()) {
				tx.rollback();
			}
			throw e;
		}

		// Publish only after the commit, so clients never see an unlock that was not committed.
		for (ResolvedFragmentState state : released) {
			FragmentLocking.publish(context, state);
		}

		return released.size();
	}

	/** One scheduled run: serialised with RPC handling; never lets an error stop the schedule. */
	static void sweepOnce(DiaryContext context) {
		try {
			int count = ResponderSerialisation.run(() -> releaseExpired(context, Instant.now()));
			if (count > 0) {
				log.info("FragmentLockExpiry: released {} expired lock(s)", count);
			}
		} catch (Throwable t) {
			log.error("FragmentLockExpiry: sweep failed; will try again at the next interval", t);
		}
	}

	/** Start the periodic sweep. The caller shuts the executor down when the Responder stops. */
	public static ScheduledExecutorService schedule(DiaryContext context) {
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
			Thread thread = new Thread(runnable, "fragment-lock-expiry");
			thread.setDaemon(true);
			return thread;
		});
		long seconds = SWEEP_INTERVAL.toSeconds();
		executor.scheduleWithFixedDelay(() -> sweepOnce(context), seconds, seconds, TimeUnit.SECONDS);
		log.info("FragmentLockExpiry: sweeping every {} s; lock timeout {} s", seconds, context.getConfig().getFragmentLockTtl().toSeconds());
		return executor;
	}
}
