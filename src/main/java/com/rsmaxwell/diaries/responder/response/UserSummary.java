package com.rsmaxwell.diaries.responder.response;

import com.rsmaxwell.diaries.responder.dto.PersonDTO;

/**
 * 0086-FEAT: one user as listUsers and updateUser show it to an ADMIN. Never the password hash, the
 * phone number or the credentials version.
 */
public record UserSummary(
        Long id,
        Long version,
        String username,
        String firstName,
        String lastName,
        String knownas,
        String email,
        String status,
        String role) {

    public static UserSummary of(PersonDTO person) {
        return new UserSummary(person.getId(), person.getVersion(), person.getUsername(), person.getFirstName(),
                person.getLastName(), person.getKnownas(), person.getEmail(),
                person.getStatus() == null ? null : person.getStatus().name(),
                person.getRole() == null ? null : person.getRole().name());
    }
}
