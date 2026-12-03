package com.rsmaxwell.diaries.responder.model;

import com.rsmaxwell.diaries.responder.dto.MarqueeDBDTO;

import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.NonNull;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@Entity
@Table(name = "marquee")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
public class Marquee extends Base {

	@OneToOne(optional = false)
	@JoinColumn(name = "fragment_id", nullable = false, unique = true)
	private Fragment fragment;

	@NonNull
	private Double x;

	@NonNull
	private Double y;

	@NonNull
	private Double width;

	@NonNull
	private Double height;

	public Marquee(Fragment fragment, MarqueeDBDTO dto) {
		this.id = dto.getId();
		if (fragment == null || fragment.getPage() == null)
			throw new IllegalArgumentException("Marquee requires a Fragment with a resolved Page");
		this.fragment = fragment;
		this.x = dto.getX();
		this.y = dto.getY();
		this.width = dto.getWidth();
		this.height = dto.getHeight();
		this.version = dto.getVersion();
	}

	/** Compatibility accessor: Page ownership is always derived from Fragment. */
	@jakarta.persistence.Transient
	public Page getPage() {
		return fragment == null ? null : fragment.getPage();
	}

	public boolean keyFieldsChanged(Marquee other) {
		if (this.id.longValue() != other.id.longValue()) {
			return true;
		}

		return false;
	}
}
