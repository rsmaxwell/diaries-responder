package com.rsmaxwell.diaries.responder.utilities;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.validator.routines.EmailValidator;

import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

/**
 * One text field of a registration request, checked in steps. Each refusal is a 400
 * {@link RpcStatusException} with a reason code and values (0084-DEF, 0088-FEAT: the {@code field...}
 * codes of {@link DiariesReasons}); the values are the field key and, where relevant, a limit —
 * never the text entered.
 */
public class Field {

	private static EmailValidator emailValidator = EmailValidator.getInstance();
	private static PhoneNumberUtil phoneNumberUtil = PhoneNumberUtil.getInstance();
	public static final String defaultRegion = "GB";

	private final String name;
	private final String value;

	public Field(String name, Map<String, Object> args) {
		this.name = name;
		if (args == null || !args.containsKey(name)) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_MISSING, name);
		}
		if (!(args.get(name) instanceof String text)) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_INVALID, name);
		}
		this.value = text;
	}

	public Field min(int limit) {
		if (value.length() < limit) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_TOO_SHORT, name, String.valueOf(limit));
		}
		return this;
	}

	public Field max(int limit) {
		if (value.length() > limit) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_TOO_LONG, name, String.valueOf(limit));
		}
		return this;
	}

	public Field pattern(String regex) {
		Pattern pattern = Pattern.compile(regex);
		Matcher matcher = pattern.matcher(value);
		if (!matcher.matches()) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_BAD_FORMAT, name);
		}
		return this;
	}

	public Field email() {
		if (!emailValidator.isValid(value)) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_BAD_EMAIL, name);
		}
		return this;
	}

	public Field phone() {
		PhoneNumber number;
		try {
			number = phoneNumberUtil.parse(value, defaultRegion);
		} catch (Exception e) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_BAD_PHONE, name);
		}
		if (!phoneNumberUtil.isValidNumber(number)) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_BAD_PHONE, name);
		}
		return this;
	}

	@Override
	public String toString() {
		return value;
	}
}
