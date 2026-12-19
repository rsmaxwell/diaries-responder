package com.rsmaxwell.diaries.responder.handlers;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.dto.PersonDTO;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.model.UserStatus;
import com.rsmaxwell.diaries.responder.repository.PersonRepository;
import com.rsmaxwell.diaries.responder.response.UserSummary;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.mqtt.rpc.common.Reasons;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Utilities;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

/**
 * 0086-FEAT: ADMIN only. Changes another user's status (ACTIVE or DISABLED) and/or role (READER or
 * EDITOR). Arguments: id, version, status?, role?. Rules (M4 strict, M7): not your own account; never
 * an ADMIN account and never to ADMIN; an ACTIVE account needs a role; the version must match. The
 * change takes effect at the user's next token refresh (M3). Logged as ids and changes only (M9).
 */
public class UpdateUser extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(UpdateUser.class);

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", Authorization.getAccessToken(userProperties));
		Authorization.checkActive(claims);
		Authorization.checkRoleAtLeast(claims, Role.ADMIN);
		Long adminId = UserClaims.userId(claims);

		Long id = Utilities.getLong(args, "id");
		Long version = Utilities.getLong(args, "version");
		UserStatus requestedStatus = status(Utilities.getStringOrNull(args, "status"));
		Role requestedRole = role(Utilities.getStringOrNull(args, "role"));
		if (requestedStatus == null && requestedRole == null) {
			throw RpcStatusException.badRequest(Reasons.ARGUMENT_MISSING, "status");
		}

		PersonRepository personRepository = context.getPersonRepository();
		PersonDTO person = personRepository.findById(id)
				.orElseThrow(() -> RpcStatusException.notFound(DiariesReasons.USER_NOT_FOUND, id));

		if (id.equals(adminId)) {
			throw RpcStatusException.forbidden(DiariesReasons.CANNOT_CHANGE_OWN_ACCOUNT);
		}
		if (person.getRole() == Role.ADMIN) {
			throw RpcStatusException.forbidden(DiariesReasons.CANNOT_CHANGE_ADMIN);
		}

		UserStatus newStatus = requestedStatus != null ? requestedStatus : person.getStatus();
		Role newRole = requestedRole != null ? requestedRole : person.getRole();
		if (newStatus == UserStatus.ACTIVE && newRole == null) {
			throw RpcStatusException.badRequest(Reasons.ARGUMENT_MISSING, "role");
		}
		if (!version.equals(person.getVersion())) {
			throw RpcStatusException.badRequest(DiariesReasons.STALE_VERSION, version, person.getVersion());
		}

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();
		tx.begin();
		try {
			int count = personRepository.updateStatusAndRole(id, version, newStatus, newRole);
			if (count != 1) {
				Long current = personRepository.findById(id).map(PersonDTO::getVersion).orElse(version);
				throw RpcStatusException.badRequest(DiariesReasons.STALE_VERSION, version, current);
			}
			tx.commit();
		} catch (RuntimeException e) {
			if (tx.isActive()) {
				tx.rollback();
			}
			throw e;
		}

		log.info("updateUser: admin {} changed user {}: status {}->{}, role {}->{}", adminId, id, person.getStatus(),
				newStatus, person.getRole(), newRole);

		PersonDTO updated = personRepository.findById(id)
				.orElseThrow(() -> RpcStatusException.notFound(DiariesReasons.USER_NOT_FOUND, id));
		return Response.success(UserSummary.of(updated));
	}

	private static UserStatus status(String value) {
		if (value == null) {
			return null;
		}
		return switch (value) {
		case "ACTIVE" -> UserStatus.ACTIVE;
		case "DISABLED" -> UserStatus.DISABLED;
		default -> throw RpcStatusException.badRequest(Reasons.ARGUMENT_INVALID, "status");
		};
	}

	private static Role role(String value) {
		if (value == null) {
			return null;
		}
		return switch (value) {
		case "READER" -> Role.READER;
		case "EDITOR" -> Role.EDITOR;
		case "ADMIN" -> throw RpcStatusException.forbidden(DiariesReasons.CANNOT_CHANGE_ADMIN);
		default -> throw RpcStatusException.badRequest(Reasons.ARGUMENT_INVALID, "role");
		};
	}
}
