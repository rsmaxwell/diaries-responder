package com.rsmaxwell.diaries.responder.handlers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.dto.PersonDTO;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.response.UserSummary;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;

/**
 * 0086-FEAT: ADMIN only. Every user as a {@link UserSummary} (never the password hash), ordered by id.
 */
public class ListUsers extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(ListUsers.class);

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", Authorization.getAccessToken(userProperties));
		Authorization.checkActive(claims);
		Authorization.checkRoleAtLeast(claims, Role.ADMIN);

		List<UserSummary> users = new ArrayList<>();
		for (PersonDTO person : context.getPersonRepository().findAll()) {
			users.add(UserSummary.of(person));
		}
		users.sort(Comparator.comparing(UserSummary::id));
		log.info("listUsers: admin {}: {} users", UserClaims.userId(claims), users.size());
		return Response.success(users);
	}
}
