package com.rsmaxwell.diaries.responder.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mindrot.jbcrypt.BCrypt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.LogCapture;
import com.rsmaxwell.diaries.responder.dto.PersonDTO;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.model.UserStatus;
import com.rsmaxwell.diaries.responder.repository.PersonRepository;
import com.rsmaxwell.diaries.responder.response.ChangePasswordReply;
import com.rsmaxwell.diaries.responder.response.UserSummary;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Status;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

import io.jsonwebtoken.Claims;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

/**
 * 0086-FEAT: changePassword, listUsers and updateUser, with the rules of the design note (M1, M2, M4,
 * M7, M9).
 */
class UserManagementTest {

	private static final String SECRET = Base64.getEncoder().encodeToString(
			"01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
	private static final String OLD_PASSWORD = "Old-Canary-0086-pw";
	private static final String NEW_PASSWORD = "New-Canary-0086-pw";

	private static final long ADMIN = 5L;
	private static final long EDITOR = 7L;
	private static final long PENDING = 9L;
	private static final long OTHER_ADMIN = 11L;

	private final Map<Long, PersonDTO> people = new TreeMap<>();

	UserManagementTest() {
		people.put(ADMIN, person(ADMIN, "richard", UserStatus.ACTIVE, Role.ADMIN));
		people.put(EDITOR, person(EDITOR, "alice", UserStatus.ACTIVE, Role.EDITOR));
		people.put(PENDING, person(PENDING, "bob", UserStatus.PENDING, null));
		people.put(OTHER_ADMIN, person(OTHER_ADMIN, "carol", UserStatus.ACTIVE, Role.ADMIN));
	}

	// ----- changePassword -------------------------------------------------------------------------

	@Test
	void aUserChangesTheirPasswordAndGetsNewTokens() throws Exception {
		String oldRefresh = refreshToken(EDITOR, 0L);
		Response response;
		try (LogCapture logs = new LogCapture()) {
			response = new ChangePassword().handleRequest(context(), changeArgs(OLD_PASSWORD, NEW_PASSWORD), auth(EDITOR));
			assertTrue(logs.lines().stream().anyMatch(l -> l.contains("changePassword: user 7 changed password")),
					logs.lines().toString());
			logs.assertNoneContain(OLD_PASSWORD, NEW_PASSWORD);
		}

		assertEquals(Status.success(), response.status());
		ChangePasswordReply reply = (ChangePasswordReply) response.payload();
		PersonDTO stored = people.get(EDITOR);
		assertTrue(BCrypt.checkpw(NEW_PASSWORD, stored.getPasswordHash()));
		assertEquals(1L, stored.getCredentialsVersion());
		assertEquals(1L, stored.getVersion());

		Claims refresh = Authorization.parseToken(SECRET, reply.refreshToken());
		assertEquals(1L, ((Number) refresh.get("credentialsVersion")).longValue());
		assertEquals("session-7", refresh.get("sessionId"));
		assertEquals("EDITOR", Authorization.parseToken(SECRET, reply.accessToken()).get("role"));

		// M2: another session's refresh token, issued before the change, is now refused.
		RpcStatusException stale = assertThrows(RpcStatusException.class,
				() -> new RefreshToken().handleRequest(context(), Map.of("refreshToken", oldRefresh), List.of()));
		assertEquals(Status.of(401, "credentialsChanged"), stale.getStatus());
		// ... and the new one is accepted.
		assertEquals(200, new RefreshToken()
				.handleRequest(context(), Map.of("refreshToken", reply.refreshToken()), List.of()).status().code());
	}

	@Test
	void aWrongCurrentPasswordOrAWeakNewOneChangesNothing() throws Exception {
		try (LogCapture logs = new LogCapture()) {
			assertEquals(Status.of(400, "currentPasswordWrong"),
					refused(() -> new ChangePassword().handleRequest(context(), changeArgs("Wrong-Canary-0086", NEW_PASSWORD), auth(EDITOR))));
			assertEquals(Status.of(400, "fieldWeakPassword", "newPassword"),
					refused(() -> new ChangePassword().handleRequest(context(), changeArgs(OLD_PASSWORD, "weak-canary-0086-pw"), auth(EDITOR))));
			assertEquals(Status.of(400, "fieldTooShort", "newPassword", 13),
					refused(() -> new ChangePassword().handleRequest(context(), changeArgs(OLD_PASSWORD, "Sh0rt!"), auth(EDITOR))));
			assertEquals(Status.of(400, "fieldMissing", "currentPassword"),
					refused(() -> new ChangePassword().handleRequest(context(), Map.of("newPassword", NEW_PASSWORD), auth(EDITOR))));
			logs.assertNoneContain(OLD_PASSWORD, NEW_PASSWORD, "Wrong-Canary-0086", "weak-canary-0086-pw");
		}
		assertTrue(BCrypt.checkpw(OLD_PASSWORD, people.get(EDITOR).getPasswordHash()));
		assertEquals(0L, people.get(EDITOR).getCredentialsVersion());
	}

	@Test
	void changePasswordNeedsAnActiveSignedInUser() throws Exception {
		assertEquals(Status.of(401, "signInRequired"),
				refused(() -> new ChangePassword().handleRequest(context(), changeArgs(OLD_PASSWORD, NEW_PASSWORD), List.of())));
		String disabled = Authorization.getTokenWithClaims(SECRET, "access", 3600, ChronoUnit.SECONDS,
				Map.of("userId", EDITOR, "sessionId", "s", "status", "DISABLED", "role", "EDITOR"));
		assertEquals(Status.of(401, "accountNotActive"), refused(() -> new ChangePassword().handleRequest(context(),
				changeArgs(OLD_PASSWORD, NEW_PASSWORD), List.of(new UserProperty("accessToken", disabled)))));
	}

	@Test
	void signinAndRegisterNeverLogThePassword() throws Exception {
		try (LogCapture logs = new LogCapture()) {
			new Signin().handleRequest(context(), Map.of("username", "alice", "password", OLD_PASSWORD, "sessionId", "s"), List.of());
			refused(() -> new Signin().handleRequest(context(), Map.of("username", "alice", "password", "Wrong-Canary-0086", "sessionId", "s"), List.of()));
			Map<String, Object> args = new HashMap<>(Map.of("username", "dave", "password", "weak-canary-0086-pw", "firstname", "Dave",
					"lastname", "Smith", "knownas", "Dave", "email", "dave@example.com", "phone", "01256 456789"));
			new Register().handleRequest(context(), args, List.of());
			logs.assertNoneContain(OLD_PASSWORD, "Wrong-Canary-0086", "weak-canary-0086-pw");
		}
	}

	// ----- listUsers --------------------------------------------------------------------------------

	@Test
	void anAdminListsEveryUserWithoutTheirHashes() throws Exception {
		Response response = new ListUsers().handleRequest(context(), Map.of(), auth(ADMIN));
		@SuppressWarnings("unchecked")
		List<UserSummary> users = (List<UserSummary>) response.payload();
		assertEquals(List.of(ADMIN, EDITOR, PENDING, OTHER_ADMIN), users.stream().map(UserSummary::id).toList());
		assertEquals("PENDING", users.get(2).status());
		assertEquals(null, users.get(2).role());

		String json = new ObjectMapper().writeValueAsString(users);
		assertFalse(json.toLowerCase().contains("password"), json);
		assertFalse(json.contains(people.get(EDITOR).getPasswordHash()), json);
	}

	@Test
	void onlyAnAdminMayListOrUpdateUsers() throws Exception {
		assertEquals(Status.of(401, "permissionDenied"),
				refused(() -> new ListUsers().handleRequest(context(), Map.of(), auth(EDITOR))));
		assertEquals(Status.of(401, "permissionDenied"),
				refused(() -> new UpdateUser().handleRequest(context(), update(PENDING, 0L, "ACTIVE", "READER"), auth(EDITOR))));
	}

	@Test
	void personJsonNeverHasTheHash() throws Exception {
		String json = people.get(EDITOR).toJson();
		assertFalse(json.contains("passwordHash"), json);
		assertFalse(json.contains(people.get(EDITOR).getPasswordHash()), json);
	}

	// ----- updateUser -------------------------------------------------------------------------------

	@Test
	void anAdminActivatesAPendingAccountWithARole() throws Exception {
		Response response;
		try (LogCapture logs = new LogCapture()) {
			response = new UpdateUser().handleRequest(context(), update(PENDING, 0L, "ACTIVE", "READER"), auth(ADMIN));
			assertTrue(logs.lines().stream().anyMatch(
					l -> l.contains("updateUser: admin 5 changed user 9: status PENDING->ACTIVE, role null->READER")),
					logs.lines().toString());
		}
		UserSummary user = (UserSummary) response.payload();
		assertEquals("ACTIVE", user.status());
		assertEquals("READER", user.role());
		assertEquals(1L, user.version());

		// then an EDITOR, then deactivated
		new UpdateUser().handleRequest(context(), update(PENDING, 1L, null, "EDITOR"), auth(ADMIN));
		new UpdateUser().handleRequest(context(), update(PENDING, 2L, "DISABLED", null), auth(ADMIN));
		assertEquals(UserStatus.DISABLED, people.get(PENDING).getStatus());
		assertEquals(Role.EDITOR, people.get(PENDING).getRole());
	}

	@Test
	void updateUserRefusesWhatTheRulesForbid() throws Exception {
		assertEquals(Status.of(403, "cannotChangeOwnAccount"), refused(() -> updateAs(ADMIN, update(ADMIN, 0L, "DISABLED", null))));
		assertEquals(Status.of(403, "cannotChangeAdmin"), refused(() -> updateAs(ADMIN, update(OTHER_ADMIN, 0L, "DISABLED", null))));
		assertEquals(Status.of(403, "cannotChangeAdmin"), refused(() -> updateAs(ADMIN, update(EDITOR, 0L, null, "ADMIN"))));
		assertEquals(Status.of(400, "argumentMissing", "role"), refused(() -> updateAs(ADMIN, update(PENDING, 0L, "ACTIVE", null))));
		assertEquals(Status.of(400, "argumentMissing", "status"), refused(() -> updateAs(ADMIN, update(PENDING, 0L, null, null))));
		assertEquals(Status.of(400, "argumentInvalid", "status"), refused(() -> updateAs(ADMIN, update(EDITOR, 0L, "PENDING", null))));
		assertEquals(Status.of(400, "argumentInvalid", "role"), refused(() -> updateAs(ADMIN, update(EDITOR, 0L, null, "OWNER"))));
		assertEquals(Status.of(400, "staleVersion", 3, 0), refused(() -> updateAs(ADMIN, update(EDITOR, 3L, "DISABLED", null))));
		assertEquals(Status.of(404, "userNotFound", 99), refused(() -> updateAs(ADMIN, update(99L, 0L, "DISABLED", null))));
		assertEquals(UserStatus.ACTIVE, people.get(EDITOR).getStatus());
		assertEquals(0L, people.get(EDITOR).getVersion());
	}

	// ----- helpers ----------------------------------------------------------------------------------

	private Response updateAs(long caller, Map<String, Object> args) throws Exception {
		return new UpdateUser().handleRequest(context(), args, auth(caller));
	}

	private static Map<String, Object> update(Long id, Long version, String status, String role) {
		Map<String, Object> args = new HashMap<>();
		args.put("id", id);
		args.put("version", version);
		if (status != null) {
			args.put("status", status);
		}
		if (role != null) {
			args.put("role", role);
		}
		return args;
	}

	private static Map<String, Object> changeArgs(String current, String next) {
		return Map.of("currentPassword", current, "newPassword", next);
	}

	private static Status refused(Executable call) {
		return assertThrows(RpcStatusException.class, call).getStatus();
	}

	private List<UserProperty> auth(long userId) {
		PersonDTO person = people.get(userId);
		String token = Authorization.getTokenWithClaims(SECRET, "access", 3600, ChronoUnit.SECONDS,
				Map.of("userId", userId, "sessionId", "session-" + userId, "status", person.getStatus().name(), "role",
						person.getRole().name()));
		return List.of(new UserProperty("accessToken", token));
	}

	private static String refreshToken(long userId, long credentialsVersion) {
		return Authorization.getTokenWithClaims(SECRET, "refresh", 3600, ChronoUnit.SECONDS,
				Map.of("userId", userId, "sessionId", "other-session", "credentialsVersion", credentialsVersion));
	}

	private static PersonDTO person(long id, String username, UserStatus status, Role role) {
		return PersonDTO.builder().id(id).version(0L).credentialsVersion(0L).username(username)
				.passwordHash(BCrypt.hashpw(OLD_PASSWORD, BCrypt.gensalt(4))).firstName("First").lastName("Last")
				.knownas(username).email(username + "@example.com").countryCode(44).nationalNumber(1234567890L)
				.status(status).role(role).build();
	}

	private PersonDTO copy(PersonDTO p) {
		return PersonDTO.builder().id(p.getId()).version(p.getVersion()).credentialsVersion(p.getCredentialsVersion())
				.username(p.getUsername()).passwordHash(p.getPasswordHash()).firstName(p.getFirstName())
				.lastName(p.getLastName()).knownas(p.getKnownas()).email(p.getEmail()).countryCode(p.getCountryCode())
				.nationalNumber(p.getNationalNumber()).status(p.getStatus()).role(p.getRole()).build();
	}

	private DiaryContext context() {
		PersonRepository repository = (PersonRepository) Proxy.newProxyInstance(PersonRepository.class.getClassLoader(),
				new Class<?>[] { PersonRepository.class }, (proxy, method, a) -> switch (method.getName()) {
				case "findById" -> Optional.ofNullable(people.get((Long) a[0])).map(this::copy);
				case "findByUsername" -> people.values().stream().filter(p -> p.getUsername().equals(a[0])).findFirst().map(this::copy);
				case "findAll" -> {
					List<PersonDTO> all = new ArrayList<>();
					people.values().forEach(p -> all.add(copy(p)));
					yield all;
				}
				case "updatePassword" -> {
					PersonDTO p = people.get((Long) a[0]);
					if (p == null || !p.getVersion().equals(a[1])) {
						yield 0;
					}
					p.setPasswordHash((String) a[2]);
					p.setCredentialsVersion(p.getCredentialsVersion() + 1);
					p.setVersion(p.getVersion() + 1);
					yield 1;
				}
				case "updateStatusAndRole" -> {
					PersonDTO p = people.get((Long) a[0]);
					if (p == null || !p.getVersion().equals(a[1])) {
						yield 0;
					}
					p.setStatus((UserStatus) a[2]);
					p.setRole((Role) a[3]);
					p.setVersion(p.getVersion() + 1);
					yield 1;
				}
				default -> null;
				});
		boolean[] active = { false };
		EntityTransaction tx = (EntityTransaction) Proxy.newProxyInstance(EntityTransaction.class.getClassLoader(),
				new Class<?>[] { EntityTransaction.class }, (proxy, method, a) -> switch (method.getName()) {
				case "begin" -> {
					active[0] = true;
					yield null;
				}
				case "commit", "rollback" -> {
					active[0] = false;
					yield null;
				}
				case "isActive" -> active[0];
				default -> null;
				});
		EntityManager em = (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(),
				new Class<?>[] { EntityManager.class },
				(proxy, method, a) -> method.getName().equals("getTransaction") ? tx : null);
		DiaryContext context = new DiaryContext();
		context.setPersonRepository(repository);
		context.setEntityManager(em);
		context.setSecret(SECRET);
		context.setRefreshPeriod(300);
		context.setRefreshExpiration(3600);
		return context;
	}
}
