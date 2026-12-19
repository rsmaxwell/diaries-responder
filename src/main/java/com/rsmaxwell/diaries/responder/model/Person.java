package com.rsmaxwell.diaries.responder.model;

import com.rsmaxwell.diaries.responder.dto.PersonDTO;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.NonNull;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@Entity
@Table(name = "person")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
public class Person extends Base {

	@NonNull
	@Column(name = "username", unique = true)
	private String username;

	// 0084-DEF: never in toString (logs).
	@ToString.Exclude
	@NonNull
	@Column(name = "passwordHash")
	private String passwordHash;

	@NonNull
	@Column(name = "firstName")
	private String firstName;

	@NonNull
	@Column(name = "lastName")
	private String lastName;

	@NonNull
	@Column(name = "knownas")
	private String knownas;

	@NonNull
	@Column(name = "email")
	private String email;

	@NonNull
	@Column(name = "countryCode")
	private Integer countryCode;

	@NonNull
	@Column(name = "nationalNumber")
	private Long nationalNumber;

	@NonNull
	@Enumerated(EnumType.STRING)
	@Column(name = "status")
	private UserStatus status;

	@Enumerated(EnumType.STRING)
	@Column(name = "role")
	private Role role;

	// 0086-FEAT (M2): incremented when the password changes; carried in the refresh token, so other
	// sessions must sign in again at their next refresh.
	@Builder.Default
	@Column(name = "credentialsVersion", nullable = false, columnDefinition = "bigint DEFAULT 0")
	private Long credentialsVersion = 0L;

	public Person(String username, String passwordHash, String firstName, String lastName, String knownas,
			String email, Integer countryCode, Long nationalNumber, UserStatus status, Role role) {
		this.username = username;
		this.passwordHash = passwordHash;
		this.firstName = firstName;
		this.lastName = lastName;
		this.knownas = knownas;
		this.email = email;
		this.countryCode = countryCode;
		this.nationalNumber = nationalNumber;
		this.status = status;
		this.role = role;
		this.credentialsVersion = 0L;
	}

	public Person(PersonDTO dto) {
		this.id = dto.getId();
		this.username = dto.getUsername();
		this.passwordHash = dto.getPasswordHash();
		this.firstName = dto.getFirstName();
		this.lastName = dto.getLastName();
		this.knownas = dto.getKnownas();
		this.email = dto.getEmail();
		this.countryCode = dto.getCountryCode();
		this.nationalNumber = dto.getNationalNumber();
		this.version = dto.getVersion();
		this.status = dto.getStatus();
		this.role = dto.getRole();
		this.credentialsVersion = dto.getCredentialsVersion() == null ? 0L : dto.getCredentialsVersion();
	}
}
