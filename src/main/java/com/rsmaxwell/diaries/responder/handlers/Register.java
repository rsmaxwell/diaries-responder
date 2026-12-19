package com.rsmaxwell.diaries.responder.handlers;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.mindrot.jbcrypt.BCrypt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;
import com.rsmaxwell.diaries.responder.dto.PersonDTO;
import com.rsmaxwell.diaries.responder.model.Person;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.model.UserStatus;
import com.rsmaxwell.diaries.responder.repository.PersonRepository;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.Field;
import com.rsmaxwell.diaries.responder.utilities.PasswordRule;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Status;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

public class Register extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(Register.class);
	public static final PhoneNumberUtil phoneNumberUtil = PhoneNumberUtil.getInstance();
	public static final String defaultRegion = "GB";

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {
		log.trace("Entering method");

		DiaryContext context = (DiaryContext) ctx;
		PersonRepository personRepository = context.getPersonRepository();

		Person person;
		try {
			person = validate(personRepository, args);
		} catch (RpcStatusException refused) {
			// 0084-DEF, 0088-FEAT: the reply's status carries a code and values for the Editor to word.
			log.info("Register: refused: {} {}", refused.getReason(), refused.getInserts());
			return Response.status(refused.getStatus(), null);
		} catch (Exception e) {
			// 0084-DEF (F4): for example the username lookup failed; detail logged, never sent.
			log.error("Register: could not check the new registration", e);
			return Response.refusal(Status.INTERNAL_ERROR, DiariesReasons.REGISTRATION_FAILED);
		}

		EntityManager entityManager = context.getEntityManager();
		EntityTransaction tx = null;
		try {
			tx = entityManager.getTransaction();
			tx.begin();

			entityManager.persist(person);

			tx.commit();

			// 0084-DEF: id and username only (Person.toString included the password hash).
			log.info("Person Registered: id={} username={}", person.getId(), person.getUsername());

			return Response.success(person.getId());

		} catch (Exception e) {
			// 0084-DEF (F4): a failure while saving is a server error with a fixed reason;
			// the detail is logged, never sent.
			log.error("Register: could not save the new person", e);
			if (tx != null && tx.isActive()) {
				tx.rollback();
			}
			return Response.refusal(Status.INTERNAL_ERROR, DiariesReasons.REGISTRATION_FAILED);
		}
	}

	private Person validate(PersonRepository personRepository, Map<String, Object> args) throws Exception {

		String username = new Field("username", args).min(3).max(20).toString();
		// 0086-FEAT (M1): the shared password rule (13 to 64 characters, 72 bytes, four kinds of character).
		String password = PasswordRule.check("password", args);
		String firstname = new Field("firstname", args).min(3).max(20).toString();
		String lastname = new Field("lastname", args).min(3).max(20).toString();
		String knownas = new Field("knownas", args).min(3).max(20).toString();
		String email = new Field("email", args).email().toString();
		String phone = new Field("phone", args).phone().toString();

		Optional<PersonDTO> optional = personRepository.findByUsername(username);
		if (optional.isPresent()) {
			throw RpcStatusException.badRequest(DiariesReasons.ALREADY_REGISTERED);
		}

		String passwordHash = BCrypt.hashpw(password, BCrypt.gensalt());

		PhoneNumber phoneNumber = null;
		try {
			phoneNumber = phoneNumberUtil.parse(phone, defaultRegion);
		} catch (Exception e) {
			throw RpcStatusException.badRequest(DiariesReasons.FIELD_BAD_PHONE, "phone");
		}
		int countryCode = phoneNumber.getCountryCode();
		long nationalNumber = phoneNumber.getNationalNumber();

		UserStatus status = UserStatus.PENDING;
		Role role = null;

		return new Person(username, passwordHash, firstname, lastname, knownas, email, countryCode, nationalNumber, status, role);
	}
}
