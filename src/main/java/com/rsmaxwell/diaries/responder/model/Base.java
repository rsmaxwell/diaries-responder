package com.rsmaxwell.diaries.responder.model;

import java.util.Objects;

import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@MappedSuperclass
@SuperBuilder
@Data
@NoArgsConstructor
@AllArgsConstructor
public abstract class Base {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "id", nullable = false, unique = true)
	protected Long id;

	@Builder.Default
	@Column(name = "version", nullable = false, columnDefinition = "bigint DEFAULT 0")
	protected Long version = 0L;

	public void checkAndIncrementVersion(Base other) throws Exception {
		if (!Objects.equals(version, other.version)) {
			// 0090-CHG: inserts are never null; a missing version is a missing argument.
			if (version == null || other.version == null) {
				throw RpcStatusException.badRequest(com.rsmaxwell.mqtt.rpc.common.Reasons.ARGUMENT_MISSING, "version");
			}
			throw RpcStatusException.badRequest(DiariesReasons.STALE_VERSION, version, other.version);
		}

		version += 1;
	}

	public void incrementVersion() {
		version += 1;
	}
}
