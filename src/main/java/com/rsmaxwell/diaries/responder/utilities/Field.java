package com.rsmaxwell.diaries.responder.utilities;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.validator.routines.EmailValidator;

import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;

/**
 * One text field of a registration request, checked in steps. Each refusal is a
 * {@link RegistrationRefused} with a code and values (0084-DEF); the values are the field key and,
 * where relevant, a limit — never the text entered.
 */
public class Field {

	private static EmailValidator emailValidator = EmailValidator.getInstance();
	private static PhoneNumberUtil phoneNumberUtil = PhoneNumberUtil.getInstance();
	public static final String defaultRegion = "GB";

	private final String name;
	private final String value;

	public Field(String name, Map<String, Object> args) throws RegistrationRefused {
		this.name = name;
		if (args == null || !args.containsKey(name)) {
			throw RegistrationRefused.refuse("missing", name);
		}
		if (!(args.get(name) instanceof String text)) {
			throw RegistrationRefused.refuse("invalid", name);
		}
		this.value = text;
	}

	public Field min(int limit) throws RegistrationRefused {
		if (value.length() < limit) {
			throw RegistrationRefused.refuse("tooShort", name, String.valueOf(limit));
		}
		return this;
	}

	public Field max(int limit) throws RegistrationRefused {
		if (value.length() > limit) {
			throw RegistrationRefused.refuse("tooLong", name, String.valueOf(limit));
		}
		return this;
	}

	public Field pattern(String regex) throws RegistrationRefused {
		Pattern pattern = Pattern.compile(regex);
		Matcher matcher = pattern.matcher(value);
		if (!matcher.matches()) {
			throw RegistrationRefused.refuse("badFormat", name);
		}
		return this;
	}

	public Field email() throws RegistrationRefused {
		if (!emailValidator.isValid(value)) {
			throw RegistrationRefused.refuse("badEmail", name);
		}
		return this;
	}

	public Field phone() throws RegistrationRefused {
		PhoneNumber number;
		try {
			number = phoneNumberUtil.parse(value, defaultRegion);
		} catch (Exception e) {
			throw RegistrationRefused.refuse("badPhone", name);
		}
		if (!phoneNumberUtil.isValidNumber(number)) {
			throw RegistrationRefused.refuse("badPhone", name);
		}
		return this;
	}

	@Override
	public String toString() {
		return value;
	}
}
