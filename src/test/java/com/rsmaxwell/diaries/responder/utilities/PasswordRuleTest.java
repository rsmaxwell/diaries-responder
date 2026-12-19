package com.rsmaxwell.diaries.responder.utilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.mqtt.rpc.common.Status;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

/** 0086-FEAT (M1): the shared password rule, matching the Editor's PasswordStrength. */
class PasswordRuleTest {

	private static Status refusal(String password) {
		return assertThrows(RpcStatusException.class, () -> PasswordRule.check("newPassword", Map.of("newPassword", password)))
				.getStatus();
	}

	@Test
	void acceptsAStrongPasswordOf13To64Characters() {
		assertEquals("Abcdefghij1!x", PasswordRule.check("newPassword", Map.of("newPassword", "Abcdefghij1!x")));
		String longest = "Aa1#" + "z".repeat(60);
		assertEquals(longest, PasswordRule.check("newPassword", Map.of("newPassword", longest)));
		assertEquals("Pound\u00a3sign-is-ok1", PasswordRule.check("newPassword", Map.of("newPassword", "Pound\u00a3sign-is-ok1")));
	}

	@Test
	void refusesTooShortTooLongAndTooManyBytes() {
		assertEquals(Status.of(400, "fieldTooShort", "newPassword", 13), refusal("Abcdefghij1!"));
		assertEquals(Status.of(400, "fieldTooLong", "newPassword", 64), refusal("Aa1#" + "z".repeat(61)));
		// 44 characters but 84 bytes in UTF-8: over BCrypt's 72.
		assertEquals(Status.of(400, "fieldTooManyBytes", "newPassword", 72), refusal("Aa1!" + "\u00e9".repeat(40)));
	}

	@Test
	void needsUpperLowerDigitAndSpecial() {
		Status weak = Status.of(400, "fieldWeakPassword", "newPassword");
		assertEquals(weak, refusal("abcdefghij1!x"));
		assertEquals(weak, refusal("ABCDEFGHIJ1!X"));
		assertEquals(weak, refusal("Abcdefghijk!x"));
		assertEquals(weak, refusal("Abcdefghij12x"));
	}

	@Test
	void aMissingOrNonTextPasswordIsAFieldRefusal() {
		assertEquals(Status.of(400, "fieldMissing", "newPassword"),
				assertThrows(RpcStatusException.class, () -> PasswordRule.check("newPassword", Map.of())).getStatus());
		assertEquals(Status.of(400, "fieldInvalid", "newPassword"),
				assertThrows(RpcStatusException.class, () -> PasswordRule.check("newPassword", Map.of("newPassword", 5)))
						.getStatus());
	}
}
