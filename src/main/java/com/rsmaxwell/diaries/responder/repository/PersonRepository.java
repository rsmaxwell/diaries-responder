package com.rsmaxwell.diaries.responder.repository;

import java.util.Optional;

import com.rsmaxwell.diaries.responder.dto.PersonDTO;
import com.rsmaxwell.diaries.responder.model.Person;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.model.UserStatus;

public interface PersonRepository extends CrudRepository<Person, PersonDTO, Long> {

	Optional<PersonDTO> findByUsername(String username);

	/** 0086-FEAT: new hash at the given version; increments credentialsVersion and version. */
	int updatePassword(Long id, Long version, String passwordHash);

	/** 0086-FEAT: new status and role at the given version; increments version. */
	int updateStatusAndRole(Long id, Long version, UserStatus status, Role role);
}