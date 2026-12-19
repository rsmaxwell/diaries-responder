package com.rsmaxwell.diaries.responder.utilities;

import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;

import com.rsmaxwell.diaries.responder.dto.PersonDTO;

/**
 * 0086-FEAT: the access and refresh tokens issued at sign-in, at refresh and after a password change,
 * built in one place. The refresh token carries the person's credentialsVersion (M2): RefreshToken
 * refuses it once the password has changed.
 */
public final class Tokens {

	public static final String CREDENTIALS_VERSION = "credentialsVersion";

	private Tokens() {
	}

	/** An access token for the person in the given session (lifetime: refreshPeriod). */
	public static String accessToken(DiaryContext context, PersonDTO person, String sessionId) {
		Map<String, Object> claims = new HashMap<String, Object>();
		claims.put("userId", person.getId());
		claims.put("username", person.getUsername());
		claims.put("knownAs", person.getKnownas());
		claims.put("sessionId", sessionId);
		claims.put("status", person.getStatus().name());
		claims.put("role", person.getRole().name());
		return Authorization.getTokenWithClaims(context.getSecret(), "access", context.getRefreshPeriod(),
				ChronoUnit.SECONDS, claims);
	}

	/** A refresh token for the person in the given session (lifetime: refreshExpiration). */
	public static String refreshToken(DiaryContext context, PersonDTO person, String sessionId) {
		Map<String, Object> claims = new HashMap<String, Object>();
		claims.put("userId", person.getId());
		claims.put("sessionId", sessionId);
		claims.put(CREDENTIALS_VERSION, person.getCredentialsVersion() == null ? 0L : person.getCredentialsVersion());
		return Authorization.getTokenWithClaims(context.getSecret(), "refresh", context.getRefreshExpiration(),
				ChronoUnit.SECONDS, claims);
	}
}
