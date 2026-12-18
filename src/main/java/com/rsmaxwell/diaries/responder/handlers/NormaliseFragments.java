package com.rsmaxwell.diaries.responder.handlers;

import java.util.List;
import java.util.Map;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.repository.FragmentRepository;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.FragmentSequenceNormaliser;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Utilities;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

public class NormaliseFragments extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(NormaliseFragments.class);
	static private ObjectMapper mapper = new ObjectMapper();

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		log.info("NormaliseFragments.handleRequest");

		String accessToken = Authorization.getAccessToken(userProperties);
		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", accessToken);
		Authorization.checkActive(claims);
		Authorization.checkRoleAtLeast(claims, Role.EDITOR);
		log.info("NormaliseFragments.handleRequest: Authorization.check: OK!");

		FragmentRepository fragmentRepository = context.getFragmentRepository();

		log.info("NormaliseFragments.handleRequest: get the date arguments");

		Integer year;
		Integer month = null;
		Integer day = null;
		FragmentPlacement placement;
		try {
			year = Utilities.getInteger(args, "year");
			Object requestedPlacement = args.get("placement");
			placement = requestedPlacement == null ? FragmentPlacement.DATED
					: FragmentPlacement.valueOf(requestedPlacement.toString());
			if (placement == FragmentPlacement.DATED) {
				month = Utilities.getInteger(args, "month");
				day = Utilities.getInteger(args, "day");
				try {
					java.time.LocalDate.of(year, month, day);
				} catch (java.time.DateTimeException invalidDate) {
					throw RpcStatusException.badRequest(DiariesReasons.DATE_INVALID, String.valueOf(year),
							String.valueOf(month), String.valueOf(day));
				}
			} else {
				if (args.containsKey("diaryId")) throw RpcStatusException.badRequest(DiariesReasons.ANNUAL_NO_PAGE);
			}
		} catch (RpcStatusException e) {
			throw e;
		} catch (Exception e) {
			// 0088-FEAT: for example an unknown placement; a fixed reason, the cause logged here.
			log.info("NormaliseFragments.handleRequest: args: " + mapper.writeValueAsString(args), e);
			throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID);
		}

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();

		List<Fragment> updates;

		tx.begin();
		try {
			updates = placement == FragmentPlacement.DATED
					? FragmentSequenceNormaliser.normaliseDate(fragmentRepository, year, month, day)
					: FragmentSequenceNormaliser.normaliseAnnual(fragmentRepository, year, placement);
			tx.commit();

		} catch (Exception ex) {
			if (tx.isActive()) {
				tx.rollback();
			}
			throw ex;
		}

		FragmentSequenceNormaliser.publish(context, updates);

		return Response.success(updates.size());
	}
}
