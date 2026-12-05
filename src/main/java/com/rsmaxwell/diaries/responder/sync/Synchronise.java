package com.rsmaxwell.diaries.responder.sync;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.MqttSubscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.config.Config;
import com.rsmaxwell.diaries.responder.config.User;
import com.rsmaxwell.diaries.responder.dto.DiaryDTO;
import com.rsmaxwell.diaries.responder.dto.FragmentDBDTO;
import com.rsmaxwell.diaries.responder.dto.FragmentPublishDTO;
import com.rsmaxwell.diaries.responder.dto.MarqueeDBDTO;
import com.rsmaxwell.diaries.responder.dto.PageDTO;
import com.rsmaxwell.diaries.responder.model.Diary;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.Marquee;
import com.rsmaxwell.diaries.responder.model.Page;
import com.rsmaxwell.diaries.responder.repository.DiaryRepository;
import com.rsmaxwell.diaries.responder.repository.FragmentRepository;
import com.rsmaxwell.diaries.responder.repository.MarqueeRepository;
import com.rsmaxwell.diaries.responder.repository.PageRepository;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

public class Synchronise {

	private static final Logger log = LoggerFactory.getLogger(Synchronise.class);

	static final String clientID_sync_pub = "syncronise-pub";
	static final String clientID_sync_sub = "syncronise-sub";

	/*
	 * Capture the retained tree one non-overlapping top-level branch at a time.
	 *
	 * Mosquitto limits queued QoS 1/2 messages per client. A single diaries/#
	 * subscription can therefore fill the broker queue before the drain marker is
	 * enqueued once the retained tree becomes large enough. Mosquitto silently drops
	 * subsequent queued messages at that limit, so the marker can be lost even though
	 * all connections remain healthy.
	 *
	 * These filters are deliberately non-overlapping. We keep every subscription active
	 * after its replay drains so the temporary snapshot client continues to observe the
	 * reconciliation publishes/tombstones before validateMapKeys() runs.
	 */
	static final String[] SNAPSHOT_TOPIC_FILTERS = {
			"diaries/diaries/#",
			"diaries/pages/#",
			"diaries/fragments/#",
			"diaries/marquees/#",
			"diaries/images/#",
			"diaries/dates/#",
            "diaries/years/#",
			"diaries/people/#",
			"diaries/roles/#"
	};

    public void perform(Config config, DiaryContext context, String server, User user) throws Exception {
        String suffix=java.util.UUID.randomUUID().toString();
        runLifecycle(
                () -> TemporaryMqttClient.open(server, clientID_sync_pub + "-" + suffix,
                        TemporaryMqttClient.DisconnectPolicy.GRACEFUL),
                () -> TemporaryMqttClient.open(server, clientID_sync_sub + "-" + suffix,
                        TemporaryMqttClient.DisconnectPolicy.FORCED),
                (publisher, subscriber) -> reconcile(config, context, user, publisher.client(), subscriber.client()),
                (publisher, manifest) -> publishManifest(publisher.client(), manifest.payload()),
                manifest -> {
                    context.setRetainedManifest(manifest);
                    log.info("Published retained manifest: {}", manifest.counts());
                });
    }

    @FunctionalInterface
    interface ResourceFactory<R extends AutoCloseable> {
        R open() throws Exception;
    }

    @FunctionalInterface
    interface Reconciliation<R extends AutoCloseable> {
        RetainedManifest reconcile(R publisher, R subscriber) throws Exception;
    }

    @FunctionalInterface
    interface ManifestPublication<R extends AutoCloseable> {
        void publish(R publisher, RetainedManifest manifest) throws Exception;
    }

    /**
     * The production ownership and publication sequence, with narrow operation
     * seams for deterministic failure tests. Reconciliation includes invalidation
     * and validation. Publication must return only after broker acknowledgement.
     */
    static <R extends AutoCloseable> void runLifecycle(ResourceFactory<R> publisherFactory,
            ResourceFactory<R> subscriberFactory, Reconciliation<R> reconciliation,
            ManifestPublication<R> publication, Consumer<RetainedManifest> recordManifest) throws Exception {
        // Reverse declaration order closes the subscriber before the publisher;
        // try-with-resources also preserves primary and suppressed exceptions.
        try (R publisher = publisherFactory.open(); R subscriber = subscriberFactory.open()) {
            RetainedManifest manifest = Objects.requireNonNull(reconciliation.reconcile(publisher, subscriber));
            publication.publish(publisher, manifest);
            recordManifest.accept(manifest);
        }
    }

    private RetainedManifest reconcile(Config config, DiaryContext context, User user,
            MqttAsyncClient publisher, MqttAsyncClient subscriber) throws Exception {
        MqttConnectionOptions publisherOptions=connectionOptions(user);
        publisher.connect(publisherOptions).waitForCompletion(10000);
        // An old count is not authoritative while reconciliation is in progress.
        context.setRetainedManifest(null);
        publishManifest(publisher, new byte[0]);

        ConcurrentHashMap<String,String> topicTreeMap=new ConcurrentHashMap<>();
        SynchroniseCallback sync=new SynchroniseCallback(topicTreeMap);
        subscriber.setCallback(sync);
        MqttConnectionOptions snapshotOptions=connectionOptions(user);
        // MQTT 5 flow control: at most twenty QoS-1/2 publications may be
        // unacknowledged on the snapshot connection at once. Mosquitto therefore
        // feeds the retained tree in bounded batches without application sleeps.
        snapshotOptions.setReceiveMaximum(SynchroniseCallback.SNAPSHOT_RECEIVE_MAXIMUM);
        subscriber.connect(snapshotOptions).waitForCompletion(10000);

        // Keep the barrier outside diaries/# so it never overlaps a retained-state
        // subscription. Both replay and barrier use QoS 1. Subscribe to the barrier
        // first, then add one non-overlapping retained branch at a time and wait for
        // its marker before adding the next branch. Receive Maximum supplies
        // protocol-level back-pressure while the per-branch split keeps the queued
        // replay below the broker's finite per-client queue.
        subscriber.subscribe(new MqttSubscription(sync.barrierFilter(),SynchroniseCallback.BARRIER_QOS)).waitForCompletion(10000);
        for(String topicFilter:SNAPSHOT_TOPIC_FILTERS) {
            log.info("Capturing retained MQTT snapshot branch: {}",topicFilter);
            subscriber.subscribe(new MqttSubscription(topicFilter,SynchroniseCallback.SNAPSHOT_QOS)).waitForCompletion(10000);
            sync.awaitDrained(publisher);
            log.info("Retained MQTT snapshot branch drained: {} ({} topics captured total)",topicFilter,topicTreeMap.size());
        }
        Map<String,String> databaseMap=context.loadFromDatabase();
        log.info("sizeof(topicTreeMap) = {}",topicTreeMap.size());
        log.info("sizeof(databaseMap) = {}",databaseMap.size());
        addNewEntries(publisher,topicTreeMap,databaseMap);
        removeOrphanEntries(publisher,topicTreeMap,databaseMap);
        if(config.isNormaliseOnStartup()) {
            sync.awaitDrained(publisher);
            normaliseDiarySequence(publisher,context);
            normalisePageSequence(publisher,context);
            normaliseFragmentSequence(publisher,context);
        }
        sync.awaitDrained(publisher);
        validateMapKeys(topicTreeMap,databaseMap);
        if (!topicTreeMap.keySet().equals(databaseMap.keySet())) {
            throw new IllegalStateException("Cannot publish manifest: retained tree keys do not match database");
        }
        return new RetainedManifest(topicTreeMap.keySet());
    }

    // MQTT v5 can acknowledge a rejected publish: check the reason codes as well.
    static void publishManifest(MqttAsyncClient publisher, byte[] payload) throws Exception {
        var delivery = publisher.publish(RetainedManifest.TOPIC, payload, 1, true);
        delivery.waitForCompletion(10_000);
        var reasons = delivery.getReasonCodes();
        if (reasons != null) {
            for (int reason : reasons) {
                if (reason >= 128) {
                    throw new IllegalStateException("Manifest publication rejected by broker: " + reason);
                }
            }
        }
    }

    private static MqttConnectionOptions connectionOptions(User user) {
        MqttConnectionOptions options=new MqttConnectionOptions();
        options.setUserName(user.getUsername());
        options.setPassword(user.getPassword().getBytes(StandardCharsets.UTF_8));
        options.setCleanStart(true);
        // A broken snapshot must fail rather than silently reconnect with incomplete state.
        options.setAutomaticReconnect(false);
        return options;
    }

	private void normaliseDiarySequence(MqttAsyncClient client, DiaryContext context) throws Exception {
		log.debug("normaliseDiarySequence");

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();

		DiaryRepository diaryRepository = context.getDiaryRepository();

		// Sort the diaries by (1) sequence (if not null) and (2) Fallback: id (as a tie-breaker)
		// @formatter:off
		List<DiaryDTO> diaryList = StreamSupport
			.stream(diaryRepository.findAll().spliterator(), false)
		    .sorted(Comparator
			    .comparing(DiaryDTO::getSequence, Comparator.nullsLast(BigDecimal::compareTo))
			    .thenComparing(DiaryDTO::getId)).collect(Collectors.toList());
		// @formatter:on

		List<Diary> updatedDiaries = new ArrayList<>();

		BigDecimal sequence = new BigDecimal("1.0000");
		BigDecimal increment = new BigDecimal("1.0000");

		for (DiaryDTO dto : diaryList) {
			BigDecimal currentSeq = dto.getSequence();

			if (currentSeq != null && currentSeq.compareTo(sequence) == 0) {
				// log.info(String.format("diary id:%d, name:%s already has correct sequence number", dto.getId(), dto.getName()));
			} else {
				String currentSeqStr = (currentSeq != null) ? currentSeq.toPlainString() : "null";
				log.info(String.format("Updating diary id:%d: name:%s: sequence %s -> %s", dto.getId(), dto.getName(), currentSeqStr, sequence.toPlainString()));

				Diary diary = new Diary(dto);
				diary.setSequence(sequence);
				updatedDiaries.add(diary);
			}

			sequence = sequence.add(increment);
		}

		if (!updatedDiaries.isEmpty()) {
			tx.begin();

			// Publish the updated diaries to the database
			try {
				for (Diary diary : updatedDiaries) {
					diaryRepository.update(diary);
				}

				tx.commit();

			} catch (Exception ex) {
				tx.rollback();
				throw ex;
			}

			// Publish the updated diaries to the topic tree
			for (Diary diary : updatedDiaries) {
				log.info(String.format("publishing diary id: %d, name: %s, sequence: %s", diary.getId(), diary.getName(), diary.getSequence().toPlainString()));
				DiaryDTO diaryDTO = new DiaryDTO(diary);
				diaryDTO.publish(client);
			}
		}
	}

	private void normalisePageSequence(MqttAsyncClient client, DiaryContext context) throws Exception {
		log.debug("normalisePageSequence");

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();

		DiaryRepository diaryRepository = context.getDiaryRepository();
		PageRepository pageRepository = context.getPageRepository();

		for (DiaryDTO diaryDTO : diaryRepository.findAll()) {
			Long diaryId = diaryDTO.getId();
			Diary diary;
			Optional<DiaryDTO> optional = diaryRepository.findById(diaryId);
			if (optional.isEmpty()) {
				throw new Exception(String.format("Could not find diaryId: %d", diaryId));
			} else {
				diary = new Diary(optional.get());
			}

			// Sort the diaries by (1) sequence (if not null) and (2) Fallback: id (as a tie-breaker)
			// @formatter:off
			List<PageDTO> pageList = StreamSupport
				.stream(pageRepository.findAllByDiary(diaryId).spliterator(), false)
					.sorted(Comparator
					.comparing(PageDTO::getSequence, Comparator.nullsLast(BigDecimal::compareTo))
					.thenComparing(PageDTO::getId)).collect(Collectors.toList());
			// @formatter:on

			List<Page> updatedPages = new ArrayList<>();

			BigDecimal sequence = new BigDecimal("1.0000");
			BigDecimal increment = new BigDecimal("1.0000");

			for (PageDTO dto : pageList) {
				BigDecimal currentSeq = dto.getSequence();

				if (currentSeq != null && currentSeq.compareTo(sequence) == 0) {
					// log.info(String.format("page id:%d, name:%s already has correct sequence number", dto.getId(), dto.getName()));
				} else {
					String currentSeqStr = (currentSeq != null) ? currentSeq.toPlainString() : "null";
					log.info(String.format("Updating page id:%d: name:%s: sequence %s -> %s", dto.getId(), dto.getName(), currentSeqStr, sequence.toPlainString()));

					Page page = new Page(diary, dto);
					page.setSequence(sequence);
					updatedPages.add(page);
				}

				sequence = sequence.add(increment);
			}

			if (!updatedPages.isEmpty()) {
				tx.begin();

				// Publish the updated pages to the database
				try {
					for (Page page : updatedPages) {
						pageRepository.update(page);
					}

					tx.commit();

				} catch (Exception ex) {
					tx.rollback();
					throw ex;
				}

				// Publish the updated pages to the topic tree
				for (Page page : updatedPages) {
					PageDTO pageDTO = new PageDTO(page);
					pageDTO.publish(client);
				}
			}
		}
	}

	private void normaliseFragmentSequence(MqttAsyncClient client, DiaryContext context) throws Exception {
		log.debug("normaliseFragmentSequence");

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();

		FragmentRepository fragmentRepository = context.getFragmentRepository();
		MarqueeRepository marqueeRepository = context.getMarqueeRepository();

		BigDecimal initial = new BigDecimal("1.0000");
		BigDecimal increment = new BigDecimal("1.0000");
		BigDecimal sequence = initial;
		Integer lastYear = null;
		Integer lastMonth = null;
		Integer lastDay = null;

		List<Fragment> updatedFragments = new ArrayList<>();

		for (FragmentDBDTO fragmentDTO : fragmentRepository.findAll()) {
			// Calendar-year editorial sequences are not DATED chronology; normalise
			// them in their own year/placement groups during annual CRUD.
			if (fragmentDTO.getPlacement() != null
					&& fragmentDTO.getPlacement() != com.rsmaxwell.diaries.responder.model.FragmentPlacement.DATED) {
				continue;
			}
			Fragment fragment = context.inflateFragment(fragmentDTO);

			boolean sameDate = Objects.equals(lastYear, fragment.getYear()) && Objects.equals(lastMonth, fragment.getMonth()) && Objects.equals(lastDay, fragment.getDay());

			if (!sameDate) {
				sequence = initial;
				lastYear = fragment.getYear();
				lastMonth = fragment.getMonth();
				lastDay = fragment.getDay();
			}

			String fragmentName = String.format("id:%d, date: %s.%s.%s", fragment.getId(), fragment.getYear(), fragment.getMonth(), fragment.getDay());

			BigDecimal currentSeq = fragment.getSequence();
			if (currentSeq != null && currentSeq.compareTo(sequence) == 0) {
				// log.info(String.format("fragment %s already has correct sequence number", fragmentName));
			} else {
				String currentSeqStr = (currentSeq != null) ? currentSeq.toPlainString() : "null";
				log.info(String.format("       fragment: %s", fragmentName));
				log.info(String.format("       %d/%d/%d: sequence %s -> %s", fragment.getYear(), fragment.getMonth(), fragment.getDay(), currentSeqStr, sequence.toPlainString()));

				fragment.setSequence(sequence);
				updatedFragments.add(fragment);
			}

			sequence = sequence.add(increment);
		}

		if (!updatedFragments.isEmpty()) {
			tx.begin();

			// Publish the updated fragments to the database
			try {
				for (Fragment fragment : updatedFragments) {
					fragmentRepository.update(fragment);
				}
				tx.commit();
			} catch (Exception ex) {
				tx.rollback();
				throw ex;
			}

			// Publish the updated fragments to the topic tree
			for (Fragment f : updatedFragments) {

				Marquee marquee = null;
				Optional<MarqueeDBDTO> optionalMarqueeDTO = marqueeRepository.findByFragment(f);
				if (optionalMarqueeDTO.isPresent()) {
					MarqueeDBDTO marqueeDTO = optionalMarqueeDTO.get();
					marquee = context.inflateMarquee(marqueeDTO);
				}

				FragmentPublishDTO dto = new FragmentPublishDTO(f, marquee);
				dto.publish(client);
			}
		}
	}

	private void addNewEntries(MqttAsyncClient client, Map<String, String> topicTreeMap, Map<String, String> databaseMap) throws Exception {

		log.debug("addNewEntries");
		int count = 0;

		// Make sure there is a matching topicTree entry for every database entry
		for (Map.Entry<String, String> entry : new TreeMap<>(databaseMap).entrySet()) {
			String topic = entry.getKey();
			String string1 = entry.getValue();
			String string2 = topicTreeMap.get(topic);

			if (!Objects.equals(string1, string2)) {
				log.info(String.format("Difference detected on topic: %s", topic));
				log.info(String.format("          DB:   %s", string1));
				log.info(String.format("          Tree: %s", string2));
				count++;
				publish(client, topic, string1);
			}
		}
		log.debug(String.format("addNewEntries: count: %d", count));
	}

	private void removeOrphanEntries(MqttAsyncClient client, Map<String, String> topicTreeMap, Map<String, String> databaseMap) throws Exception {

		log.debug("removeOrphanEntries");
		int count = 0;

		// If there is an entry in the topicTree but not in the database, then delete it
		for (Map.Entry<String, String> entry : new TreeMap<>(topicTreeMap).entrySet()) {
			String topic = entry.getKey();
			String string1 = entry.getValue();
			String string2 = databaseMap.get(topic);

			if ((string1 != null) && (string2 == null)) {
				log.info(String.format("removeOrphanEntries: removing: topic: %s, value: %s", topic, string1));
				count++;
				publish(client, topic, null);

				if (databaseMap.containsKey(topic)) {
					log.warn(String.format("Warning: tried to remove topic %s, but it's in the database!", topic));
				}
			}
		}

		log.debug(String.format("removeOrphanEntries: count: %d", count));
	}

	private void publish(MqttAsyncClient client, String topic, String value) throws Exception {
		MqttMessage message;
		if (value != null) {
			message = new MqttMessage(value.getBytes(StandardCharsets.UTF_8));
		} else {
			message = new MqttMessage(new byte[0]); // use empty payload to delete retained
		}

		message.setRetained(true); // <-- This is critical for deletes to work
		message.setQos(1);
		client.publish(topic, message).waitForCompletion();
		log.info(String.format("publish: topic: %s", topic));
		log.info(String.format("         value: %s", value));
	}

	private void validateMapKeys(Map<String, String> topicTreeMap, Map<String, String> databaseMap) {

		Set<String> topicKeys = topicTreeMap.keySet();
		Set<String> dbKeys = databaseMap.keySet();

		// Keys in topic tree but not in database
		Set<String> topicOnly = new TreeSet<>(topicKeys);
		topicOnly.removeAll(dbKeys);

		// Keys in database but not in topic tree
		Set<String> dbOnly = new TreeSet<>(dbKeys);
		dbOnly.removeAll(topicKeys);

		if (topicOnly.isEmpty() && dbOnly.isEmpty()) {
			log.info("synchronise: ok");
		} else {
			if (!topicOnly.isEmpty()) {
				log.warn("synchronise: Keys present in topic tree but missing in database:");
				topicOnly.forEach(key -> log.warn("   -> Orphan in topic tree: " + key));
			}

			if (!dbOnly.isEmpty()) {
				log.warn("synchronise: Keys present in database but missing in topic tree:");
				dbOnly.forEach(key -> log.warn("   -> Missing topic: " + key));
			}
		}
	}
}
