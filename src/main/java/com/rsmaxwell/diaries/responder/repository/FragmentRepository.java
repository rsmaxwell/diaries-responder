package com.rsmaxwell.diaries.responder.repository;

import java.math.BigDecimal;
import java.time.Instant;

import com.rsmaxwell.diaries.responder.dto.FragmentDBDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;

public interface FragmentRepository extends CrudRepository<Fragment, FragmentDBDTO, Long> {

	/** Whether any Fragment currently references this Image (null has no references). */
	boolean existsByImageId(Long imageId);

	/** DATED chronology only; annual PREAMBLE/POSTAMBLE must not be renumbered. */
	Iterable<FragmentDBDTO> findAllByDate(Integer year, Integer month, Integer day);

	/** One Diary/year/placement sequence, independent of dated entries. */
	Iterable<FragmentDBDTO> findAllByAnnualPlacement(Long diaryId, Integer year, FragmentPlacement placement);

	/**
	 * Update only a fragment's sequence and version.
	 *
	 * @return the number of updated rows; zero means that the fragment no longer
	 *         has {@code expectedVersion}
	 */
	int updateSequence(Long id, Long expectedVersion, BigDecimal sequence);

	// int updateWithMarquee(Marquee marquee) throws Exception;

	public Iterable<FragmentDBDTO> findAllWithoutMarquee();

	Iterable<FragmentDBDTO> findStaleLocks(Instant olderThan);
}