package com.rsmaxwell.diaries.responder.handlers;

import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

import io.jsonwebtoken.Claims;

/** 0086-FEAT: the caller's user id and session id from a checked access token. */
final class UserClaims {

	private UserClaims() {
	}

	static Long userId(Claims claims) {
		Object value = claims.get("userId");
		if (!(value instanceof Number number)) {
			throw RpcStatusException.unauthorized(DiariesReasons.SESSION_INVALID);
		}
		return number.longValue();
	}

	static String sessionId(Claims claims) {
		Object value = claims.get("sessionId");
		if (!(value instanceof String text)) {
			throw RpcStatusException.unauthorized(DiariesReasons.SESSION_INVALID);
		}
		return text;
	}
}
