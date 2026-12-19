package com.rsmaxwell.diaries.responder.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.dto.PersonDTO;
import com.rsmaxwell.diaries.responder.model.Person;
import com.rsmaxwell.diaries.responder.repository.PersonRepository;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Status;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

/**
 * 0084-DEF, 0088-FEAT: a refused registration replies with a status carrying a code and values
 * (never text the user entered) and no payload;
 * a failure while saving is a 500 with a fixed code; knownas needs 3 characters and the password
 * may be up to 64.
 */
class RegisterTest {

	private static final String PASSWORD = "CANARY-pw-0084-long";

	private final List<Object> persisted = new ArrayList<>();
	private boolean existing;
	private boolean failSave;
	private boolean failLookup;

	private DiaryContext context() {
		PersonRepository repository = (PersonRepository) Proxy.newProxyInstance(
				PersonRepository.class.getClassLoader(), new Class<?>[] { PersonRepository.class },
				(proxy, method, a) -> {
					if (method.getName().equals("findByUsername")) {
						if (failLookup) {
							throw new IllegalStateException("database is down: secret-detail");
						}
						return existing ? Optional.of(new PersonDTO()) : Optional.empty();
					}
					return null;
				});
		EntityTransaction tx = (EntityTransaction) Proxy.newProxyInstance(
				EntityTransaction.class.getClassLoader(), new Class<?>[] { EntityTransaction.class },
				(proxy, method, a) -> method.getName().equals("isActive") ? Boolean.TRUE : null);
		EntityManager em = (EntityManager) Proxy.newProxyInstance(
				EntityManager.class.getClassLoader(), new Class<?>[] { EntityManager.class },
				(proxy, method, a) -> {
					switch (method.getName()) {
					case "getTransaction":
						return tx;
					case "persist":
						if (failSave) {
							throw new IllegalStateException("duplicate key value: secret-detail");
						}
						persisted.add(a[0]);
						return null;
					default:
						return null;
					}
				});
		DiaryContext context = new DiaryContext();
		context.setPersonRepository(repository);
		context.setEntityManager(em);
		return context;
	}

	private static Map<String, Object> args() {
		Map<String, Object> args = new HashMap<>();
		args.put("username", "someone");
		args.put("password", PASSWORD);
		args.put("firstname", "Some");
		args.put("lastname", "Body");
		args.put("knownas", "Som");
		args.put("email", "someone@example.com");
		args.put("phone", "01256 456789");
		return args;
	}

	private Response register(Map<String, Object> args) throws Exception {
		return new Register().handleRequest(context(), args, List.of());
	}

	private static void refused(Response response, Status expected) throws Exception {
		assertEquals(expected, response.status());
		assertEquals(null, response.payload());
		String json = new ObjectMapper().writeValueAsString(response.status());
		assertFalse(json.contains(PASSWORD), json);
		assertFalse(json.contains("secret-detail"), json);
	}

	@Test
	void aValidRegistrationIsSaved() throws Exception {
		Response response = register(args());
		assertEquals(200, response.status().code());
		assertEquals(1, persisted.size());
		assertEquals("someone", ((Person) persisted.get(0)).getUsername());
	}

	@Test
	void theReasonIsSentAsACodeAndValues() throws Exception {
		Map<String, Object> args = args();
		args.put("knownas", "Al");
		Response response = register(args);
		refused(response, Status.of(400, "fieldTooShort", "knownas", 3));
		assertEquals("{\"code\":400,\"reason\":\"fieldTooShort\",\"inserts\":[\"knownas\",3]}",
				new ObjectMapper().writeValueAsString(response.status()));
		assertTrue(persisted.isEmpty());
	}

	@Test
	void thePasswordMayBeUpTo64Characters() throws Exception {
		Map<String, Object> args = args();
		args.put("password", "Aa1!" + "p".repeat(60));
		assertEquals(200, register(args).status().code());

		args.put("password", "Aa1!" + "p".repeat(61));
		refused(register(args), Status.of(400, "fieldTooLong", "password", 64));
	}

	@Test
	void thePasswordFollowsTheSharedRule() throws Exception {
		// 0086-FEAT (M1): 13 to 64 characters and four kinds of character, as in the Editor.
		Map<String, Object> args = args();
		args.put("password", "Aa1!short");
		refused(register(args), Status.of(400, "fieldTooShort", "password", 13));

		args.put("password", "alllowercase-123");
		refused(register(args), Status.of(400, "fieldWeakPassword", "password"));
		assertTrue(persisted.isEmpty());
	}

	@Test
	void eachKindOfRefusalHasItsCode() throws Exception {
		Map<String, Object> args = args();
		args.put("phone", "Hello world");
		refused(register(args), Status.of(400, "fieldBadPhone", "phone"));

		args = args();
		args.put("email", "not-an-email");
		refused(register(args), Status.of(400, "fieldBadEmail", "email"));

		args = args();
		args.remove("lastname");
		refused(register(args), Status.of(400, "fieldMissing", "lastname"));

		args = args();
		args.put("username", "x".repeat(21));
		refused(register(args), Status.of(400, "fieldTooLong", "username", 20));

		existing = true;
		refused(register(args()), Status.of(400, "alreadyRegistered"));
		assertTrue(persisted.isEmpty());
	}

	@Test
	void aFailureWhileSavingIsA500WithAFixedCode() throws Exception {
		failSave = true;
		refused(register(args()), Status.of(500, "registrationFailed"));
	}

	@Test
	void aFailureWhileCheckingIsA500WithAFixedCode() throws Exception {
		failLookup = true;
		refused(register(args()), Status.of(500, "registrationFailed"));
	}

	@Test
	void personToStringNeverIncludesThePasswordHash() throws Exception {
		register(args());
		Person person = (Person) persisted.get(0);
		assertFalse(person.toString().contains(person.getPasswordHash()), "Person.toString shows the hash");
		PersonDTO dto = new PersonDTO();
		dto.setPasswordHash("HASH-0084");
		assertFalse(dto.toString().contains("HASH-0084"), "PersonDTO.toString shows the hash");
	}
}
