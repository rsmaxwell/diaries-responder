package com.rsmaxwell.diaries.responder.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.model.Base;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.model.UserStatus;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

/**
 * A person as read from the database. 0086-FEAT (M9): people are never published to retained topics
 * (the former publish methods were unused and are removed); the password hash is never in
 * toString (0084-DEF) and never in JSON. User details go only to ADMIN in RPC replies, as
 * {@link com.rsmaxwell.diaries.responder.response.UserSummary}.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
public class PersonDTO extends Base implements Jsonable {

	private static final ObjectMapper objectMapper = new ObjectMapper();

	private String username;
	// 0084-DEF: never in toString (logs). 0086-FEAT: never in JSON.
	@ToString.Exclude
	@JsonIgnore
	private String passwordHash;
	private String firstName;
	private String lastName;
	private String knownas;
	private String email;
	private Integer countryCode;
	private Long nationalNumber;
	private UserStatus status;
	private Role role;
	@Builder.Default
	private Long credentialsVersion = 0L;

	@Override
	public String toJson() throws JsonProcessingException {
		return objectMapper.writeValueAsString(this);
	}

	@Override
	public byte[] toJsonAsBytes() throws JsonProcessingException {
		return objectMapper.writeValueAsBytes(this);
	}
}
