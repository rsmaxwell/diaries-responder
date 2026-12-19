package com.rsmaxwell.diaries.responder.utilities;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

/**
 * 0086-FEAT (M1): the one password rule, at registration and when a password is changed. It matches
 * the Editor's PasswordStrength validator: 13 to 64 characters, at most 72 bytes in UTF-8 (BCrypt's
 * limit), and at least one upper-case letter, one lower-case letter, one digit and one special
 * character. Existing passwords are not re-checked. Refusals name the field, never the text.
 */
public final class PasswordRule {

	public static final int MIN_LENGTH = 13;
	public static final int MAX_LENGTH = 64;
	public static final int MAX_BYTES = 72;

	private static final Pattern UPPER = Pattern.compile("[A-Z]");
	private static final Pattern LOWER = Pattern.compile("[a-z]");
	private static final Pattern DIGIT = Pattern.compile("[0-9]");
	/** The Editor's special characters (utilities/passwordStrength.ts). */
	private static final Pattern SPECIAL = Pattern.compile("[!@#$\u00a3%^&*()_+\\-=\\[\\]{};':\"\\\\|,.<>/?]");

	private PasswordRule() {
	}

	/** The password in args[name], checked; otherwise a 400 refusal naming the field. */
	public static String check(String name, Map<String, Object> args) {
		String password = new Field(name, args).min(MIN_LENGTH).max(MAX_LENGTH).toString();
		if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_TOO_MANY_BYTES, name, MAX_BYTES);
		}
		if (!UPPER.matcher(password).find() || !LOWER.matcher(password).find() || !DIGIT.matcher(password).find()
				|| !SPECIAL.matcher(password).find()) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_WEAK_PASSWORD, name);
		}
		return password;
	}
}
