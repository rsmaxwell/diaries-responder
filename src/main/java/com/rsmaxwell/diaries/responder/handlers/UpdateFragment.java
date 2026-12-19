package com.rsmaxwell.diaries.responder.handlers;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import com.rsmaxwell.diaries.responder.model.FragmentType;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.dto.FragmentDBDTO;
import com.rsmaxwell.diaries.responder.dto.FragmentPublishDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.LockInfo;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.repository.FragmentRepository;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.ResolvedFragmentState;
import com.rsmaxwell.diaries.responder.utilities.FragmentLocking;
import com.rsmaxwell.diaries.responder.utilities.FragmentSequenceNormaliser;
import com.rsmaxwell.diaries.responder.utilities.ImageLinkWritePolicy;
import com.rsmaxwell.diaries.responder.utilities.SequenceNumber;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Utilities;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

public class UpdateFragment extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(UpdateFragment.class);
	static private ObjectMapper mapper = new ObjectMapper();

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		log.info("UpdateFragment.handleRequest (request contents redacted)");

		String accessToken = Authorization.getAccessToken(userProperties);
		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", accessToken);
		Authorization.checkActive(claims);
		Authorization.checkRoleAtLeast(claims, Role.EDITOR);
		log.info("UpdateFragment.handleRequest: Authorization.check: OK!");

		FragmentRepository fragmentRepository = context.getFragmentRepository();

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();

		Fragment incomingFragment;
		Fragment originalFragment;
		List<Fragment> normalisedFragments;

		if (tx.isActive()) throw new IllegalStateException("UpdateFragment owns its transaction");
		tx.begin();
		try {
			Long id = Utilities.getLong(args, "id");
			Long version = Utilities.getLong(args, "version");
			BigDecimal sequence = SequenceNumber.normalise(Utilities.getBigDecimal(args, "sequence"));
			Integer year = Utilities.getInteger(args, "year");
			Integer month = args.get("month") == null ? null : Utilities.getInteger(args, "month");
			Integer day = args.get("day") == null ? null : Utilities.getInteger(args, "day");
			String text = Utilities.getString(args, "text");

			// Serialize the version/owner check with other writes to this Fragment.
			if (em.createNativeQuery("select id from fragment where id = :id for update", Long.class)
					.setParameter("id", id).getResultList().isEmpty())
				throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_NOT_FOUND, id);

			// (1) load original from DB (includes current lock state)
			originalFragment = context.inflateFragment(id);

			// (2) enforce: must own the lock
			FragmentLocking.requireLockedByCaller(originalFragment, claims);
			LockInfo originalLock = originalFragment.getLock();
			requireUnchangedIdentity(args, originalFragment);

			// (3) build incoming fragment WITHOUT taking lock fields from client
			// @formatter:off
		    FragmentDBDTO fragmentDBDTO = FragmentDBDTO.builder()
		        .id(id)
		        .version(version)
		        .year(year)
		        .month(month)
		        .day(day)
		        .sequence(sequence)
		        .text(text)
		        .pageId(originalFragment.getPageId())
                .diaryId(originalFragment.getDiaryId())
                .placement(originalFragment.getPlacement())
		        .type(originalFragment.getType())
		        .imageId(originalFragment.getImageId())
		        .imageLinkUrl(originalFragment.getImageLinkUrl())
		        .lock(originalLock) // carry lock forward so we can clear it after version bump
		        .build();
			// @formatter:on			

			// (4) check and bump the version
			incomingFragment = new Fragment(originalFragment.getPage(), fragmentDBDTO);
            try {
                com.rsmaxwell.diaries.responder.model.FragmentOwnership.requireValid(
                    incomingFragment.getPlacement(), incomingFragment.getPageId(),
                    incomingFragment.getDiaryId(), incomingFragment.getYear(),
                    incomingFragment.getMonth(), incomingFragment.getDay(), null);
            } catch (IllegalArgumentException invalid) {
                log.info("UpdateFragment: invalid ownership: {}", invalid.getMessage());
                throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID);
            }
			incomingFragment.checkAndIncrementVersion(originalFragment);
			// Preserve the loaded Image reference when imageId was omitted.
			if (originalFragment.getImage() != null) incomingFragment.setImage(originalFragment.getImage());
			applyImageSelection(context, args, incomingFragment);
			ImageLinkWritePolicy.apply(args, incomingFragment);
			if (incomingFragment.getType() == FragmentType.IMAGE)
				context.resolveFragmentState(incomingFragment).validateForWrite();

			// (5) release the lock after successful update
			incomingFragment.setLock(null); // simplest: DB columns become NULL

			// (6) save to database
			int count = fragmentRepository.update(incomingFragment);
			if (count != 1) {
				throw RpcStatusException.conflict(DiariesReasons.FRAGMENT_CHANGED, id);
			}

			// Normalise every affected date in the same transaction. This covers both a
			// date change and a sequence-only drag-and-drop reorder.
			normalisedFragments = FragmentSequenceNormaliser.normaliseAffectedDates(
					fragmentRepository,
					originalFragment,
					incomingFragment);

			tx.commit();

			/*
			 * Reload from the database so the object we publish has the same BigDecimal scale and any DB-normalised values as startup synchronisation.
			 */
			incomingFragment = context.inflateFragment(id);

		} catch (RpcStatusException e) {
			log.warn("UpdateFragment.handleRequest: request failed; rolling back transaction: {}", e.getMessage(), e);
			if (tx.isActive()) {
				tx.rollback();
			}
			throw e;
		} catch (Exception e) {
			log.error("UpdateFragment.handleRequest: unexpected error; rolling back transaction", e);
			if (tx.isActive()) {
				tx.rollback();
			}
			throw e;
		}

		// (7) get the marquee associated with the fragment (can be null)
		ResolvedFragmentState resolvedState = context.resolveFragmentState(incomingFragment);

		// (8) If the fragment keys have changed, then remove the fragment from the topicTree
		MqttAsyncClient client = context.getPublisherClient();
		if (originalFragment.keyFieldsChanged(incomingFragment)) {
			log.info("UpdateFragment.handleRequest: removing the original fragment from the TopicTree");
			FragmentPublishDTO dto = new FragmentPublishDTO(originalFragment, resolvedState.getMarquee());
			dto.remove(client);
		}

		// (9) publish the final incoming fragment and every fragment renumbered on
		// either date. De-duplicate by id because the incoming fragment may itself
		// have been renumbered.
		Map<Long, Fragment> fragmentsToPublish = new LinkedHashMap<>();
		for (Fragment fragment : normalisedFragments) {
			fragmentsToPublish.put(fragment.getId(), fragment);
		}
		fragmentsToPublish.put(incomingFragment.getId(), incomingFragment);
		log.info("UpdateFragment.handleRequest: publishing {} affected fragment(s) to the TopicTree", fragmentsToPublish.size());
		FragmentSequenceNormaliser.publish(context, fragmentsToPublish.values());

		return Response.success(incomingFragment.getId());
	}
	static void requireUnchangedIdentity(Map<String, Object> args, Fragment original) throws RpcStatusException {
		if (args.containsKey("pageId")) {
			Long pageId = args.get("pageId") == null ? null : positiveImageOrPageId("pageId", args.get("pageId"));
			if (!Objects.equals(pageId, original.getPageId()))
				throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_FIELD_FIXED, "page");
		}
        if (args.containsKey("diaryId")) {
            Long diaryId = args.get("diaryId") == null ? null : positiveImageOrPageId("diaryId", args.get("diaryId"));
            if (!Objects.equals(diaryId, original.getDiaryId()))
                throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_FIELD_FIXED, "diary");
        }
        if (args.containsKey("placement") && !Objects.equals(args.get("placement"),
                original.getPlacement() == null ? null : original.getPlacement().name()))
            throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_FIELD_FIXED, "placement");
        if (original.getPlacement() != null && original.getPlacement() != com.rsmaxwell.diaries.responder.model.FragmentPlacement.DATED
                && args.containsKey("year") && !Objects.equals(
                    args.get("year") == null ? null : Integer.valueOf(args.get("year").toString()), original.getYear()))
            throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_FIELD_FIXED, "year");
		if (args.containsKey("marqueeId"))
			throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_FIELD_FIXED, "marquee");
		if (args.containsKey("type") && !Objects.equals(args.get("type"),
				original.getType() == null ? null : original.getType().name()))
			throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_FIELD_FIXED, "type");
	}

	static void applyImageSelection(DiaryContext context, Map<String, Object> args, Fragment fragment) throws Exception {
		if (fragment.getType() != FragmentType.IMAGE) {
			if (args.get("imageId") != null || fragment.getImageId() != null)
				throw RpcStatusException.badRequest(DiariesReasons.IMAGE_NOT_ALLOWED);
			return;
		}
		if (!args.containsKey("imageId")) return; // Preserve the persisted id, including during text-only edits.
		Long imageId = args.get("imageId") == null ? null : positiveImageOrPageId("imageId", args.get("imageId"));
		try {
			fragment.setImage(context.lockImageForFragmentWrite(imageId));
		} catch (IllegalArgumentException missing) {
			// 0090-CHG: inserts are never null.
			throw imageId == null ? RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID)
					: RpcStatusException.badRequest(DiariesReasons.IMAGE_NOT_FOUND, imageId);
		}
	}

	private static Long positiveImageOrPageId(String name, Object value) throws RpcStatusException {
		try {
			if (!(value instanceof Number) && !(value instanceof String)) throw new IllegalArgumentException();
			long id = new BigDecimal(value.toString()).longValueExact();
			if (id <= 0) throw new IllegalArgumentException();
			return id;
		} catch (IllegalArgumentException | ArithmeticException invalid) {
			throw RpcStatusException.badRequest(DiariesReasons.ID_INVALID, name);
		}
	}

}
