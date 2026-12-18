package com.rsmaxwell.diaries.responder.utilities;

import java.util.List;

/**
 * Why a request was refused, as sent to the client (0084-DEF): a short code and zero or more
 * string values. The Editor maps the code to a message template with ICU-style positional
 * placeholders ({0}, {1}, ...) and inserts the values. A value is a field key (for example
 * "knownas") or a limit (for example "3"); never text the user entered.
 *
 * <p>Serialised as {@code {"code": "tooShort", "values": ["knownas", "3"]}}.
 */
public record RefusalReason(String code, List<String> values) {

	public RefusalReason {
		values = values == null ? List.of() : List.copyOf(values);
	}

	public static RefusalReason of(String code, String... values) {
		return new RefusalReason(code, List.of(values));
	}
}
