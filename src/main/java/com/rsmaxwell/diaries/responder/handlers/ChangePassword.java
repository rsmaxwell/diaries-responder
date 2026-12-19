package com.rsmaxwell.diaries.responder.handlers;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.mindrot.jbcrypt.BCrypt;

import com.rsmaxwell.diaries.responder.dto.PersonDTO;
import com.rsmaxwell.diaries.responder.repository.PersonRepository;
import com.rsmaxwell.diaries.responder.response.ChangePasswordReply;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.Field;
import com.rsmaxwell.diaries.responder.utilities.PasswordRule;
import com.rsmaxwell.diaries.responder.utilities.Tokens;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

/**
 * 0086-FEAT: a signed-in, active user changes their own password. Arguments: currentPassword,
 * newPassword (the shared PasswordRule, M1). The new hash is stored and credentialsVersion
 * incremented, so the user's other sessions must sign in again at their next refresh (M2); this
 * session gets new tokens in the reply. Passwords are never logged (M9): the log line names the
 * user id only.
 */
public class ChangePassword extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(ChangePassword.class);

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", Authorization.getAccessToken(userProperties));
		Authorization.checkActive(claims);
		Long userId = UserClaims.userId(claims);
		String sessionId = UserClaims.sessionId(claims);

		String currentPassword = new Field("currentPassword", args).toString();
		String newPassword = PasswordRule.check("newPassword", args);

		PersonRepository personRepository = context.getPersonRepository();
		PersonDTO person = personRepository.findById(userId)
				.orElseThrow(() -> RpcStatusException.unauthorized(DiariesReasons.SESSION_INVALID));

		if (!BCrypt.checkpw(currentPassword, person.getPasswordHash())) {
			log.info("changePassword: user {}: current password not correct", userId);
			throw RpcStatusException.badRequest(DiariesReasons.CURRENT_PASSWORD_WRONG);
		}

		String newHash = BCrypt.hashpw(newPassword, BCrypt.gensalt());

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();
		tx.begin();
		try {
			int count = personRepository.updatePassword(userId, person.getVersion(), newHash);
			if (count != 1) {
				Long current = personRepository.findById(userId).map(PersonDTO::getVersion).orElse(person.getVersion());
				throw RpcStatusException.badRequest(DiariesReasons.STALE_VERSION, person.getVersion(), current);
			}
			tx.commit();
		} catch (RuntimeException e) {
			if (tx.isActive()) {
				tx.rollback();
			}
			throw e;
		}

		PersonDTO updated = personRepository.findById(userId)
				.orElseThrow(() -> RpcStatusException.unauthorized(DiariesReasons.SESSION_INVALID));
		log.info("changePassword: user {} changed password", userId);

		ChangePasswordReply reply = new ChangePasswordReply(Tokens.accessToken(context, updated, sessionId),
				Tokens.refreshToken(context, updated, sessionId), context.getRefreshPeriod());
		return Response.success(reply);
	}
}
