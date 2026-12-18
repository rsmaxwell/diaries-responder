package com.rsmaxwell.diaries.responder.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.diaries.responder.utilities.Field;
import com.rsmaxwell.mqtt.rpc.common.Status;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

/**
 * 0087-DEF: with mqtt-rpc 0.0.11 a missing, null or wrong-type argument is a 400 with a reason
 * that names the argument (never its value), where before a null gave an NPE (500, or a 400 whose
 * reason was the NPE text) and a wrong type gave 500.
 */
class BadArgumentTest {

	private static final String SECRET = "CANARY-pw-0087";

	private static RpcStatusException rejected(org.junit.jupiter.api.function.Executable call) {
		RpcStatusException e = assertThrows(RpcStatusException.class, call);
		assertEquals(400, e.getStatus().code());
		assertFalse(e.getStatus().toString().contains(SECRET), e.getMessage());
		return e;
	}

	private static Map<String, Object> signin(Object password) {
		Map<String, Object> args = new HashMap<>();
		args.put("username", "someone");
		args.put("password", password);
		args.put("sessionId", "session");
		return args;
	}

	@Test
	void signinWithANullPasswordIsABadRequest() {
		// The arguments are read before the context is used, so no context is needed.
		assertEquals(Status.of(400, "argumentNull", "password"),
				rejected(() -> new Signin().handleRequest(null, signin(null), List.of())).getStatus());
	}

	@Test
	void signinWithAWrongTypeIsABadRequestThatDoesNotQuoteTheValue() {
		Map<String, Object> args = signin(SECRET);
		args.put("username", Map.of("nested", SECRET));
		assertEquals(Status.of(400, "argumentWrongType", "username", "string", "object"),
				rejected(() -> new Signin().handleRequest(null, args, List.of())).getStatus());
	}

	@Test
	void registerFieldsGiveCodesAndFieldKeys() {
		// 0084-DEF, 0088-FEAT: registration fields refuse with a code and values (see RegisterTest).
		Map<String, Object> args = new HashMap<>();
		args.put("phone", null);
		args.put("email", 123);
		assertEquals(Status.of(400, "fieldInvalid", "phone"), rejected(() -> new Field("phone", args)).getStatus());
		assertEquals(Status.of(400, "fieldInvalid", "email"), rejected(() -> new Field("email", args)).getStatus());
		assertEquals(Status.of(400, "fieldMissing", "knownas"), rejected(() -> new Field("knownas", args)).getStatus());
	}
}
