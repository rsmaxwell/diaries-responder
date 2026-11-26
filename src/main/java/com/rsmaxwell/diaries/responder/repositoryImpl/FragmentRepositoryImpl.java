package com.rsmaxwell.diaries.responder.repositoryImpl;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.query.MutationQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.dto.FragmentDBDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentType;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;
import com.rsmaxwell.diaries.responder.model.LockInfo;
import com.rsmaxwell.diaries.responder.repository.FragmentRepository;
import com.rsmaxwell.diaries.responder.utilities.SqlBuilder;
import com.rsmaxwell.diaries.responder.utilities.WhereBuilder;

import jakarta.persistence.EntityManager;

public class FragmentRepositoryImpl extends AbstractCrudRepository<Fragment, FragmentDBDTO, Long> implements FragmentRepository {

	private static final Logger log = LoggerFactory.getLogger(FragmentRepositoryImpl.class);

	public FragmentRepositoryImpl(EntityManager entityManager) {
		super(entityManager);
	}

	@Override
	public String getTable() {
		return "fragment";
	}

	@Override
	public <S extends Fragment> String getKeyValue(S entity) {
		return entity.getId().toString();
	}

	@Override
	public <S extends Fragment> void setKeyValue(S entity, Object value) {
		entity.setId((Long) value);
	}

	@Override
	public String getKeyField() {
		return "id";
	}

	@Override
	public List<String> getFields() {
		List<String> list = new ArrayList<String>();
		list.add("version");
		list.add("sequence");
		list.add("year");
		list.add("month");
		list.add("day");
		list.add("text");
		list.add("page_id");
		list.add("diary_id");
		list.add("placement");
		list.add("type");
		list.add("image_id");
		list.add("image_link_url");

		list.add("lock_user_id");
		list.add("lock_username");
		list.add("lock_known_as");
		list.add("lock_timestamp");
		list.add("lock_session_id");

		return list;
	}

	@Override
	public <S extends Fragment> List<Object> getValues(S entity) {
		List<Object> list = new ArrayList<Object>();
		list.add(entity.getVersion());
		list.add(entity.getSequence());
		list.add(entity.getYear());
		list.add(entity.getMonth());
		list.add(entity.getDay());
		list.add(entity.getText());
		list.add(entity.getPageId());
		list.add(entity.getDiaryId());
		list.add(entity.getPlacement() == null ? null : entity.getPlacement().name());
		list.add(entity.getType());
		list.add(entity.getImageId());
		list.add(entity.getImageLinkUrl());

		LockInfo lock = entity.getLock();
		if (lock == null) {
			list.add(null);
			list.add(null);
			list.add(null);
			list.add(null);
			list.add(null);
		} else {
			list.add(lock.lockUserId());
			list.add(lock.lockUserName());
			list.add(lock.lockKnownAs());
			list.add(lock.lockTimeStamp());
			list.add(lock.lockSessionId());
		}

		return list;
	}

	@Override
	public FragmentDBDTO newDTO(Object[] result) {
		Long id = getLongFromSqlResult(result, 0, null);
		Long version = getLongFromSqlResult(result, 1, null);
		BigDecimal sequence = getBigDecimalFromSqlResult(result, 2, null);
		Integer year = getIntegerFromSqlResult(result, 3, null);
		Integer month = getIntegerFromSqlResult(result, 4, null);
		Integer day = getIntegerFromSqlResult(result, 5, null);
		String text = getStringFromSqlResult(result, 6, null);
		Long pageId = getLongFromSqlResult(result, 7, null);
        Long diaryId = getLongFromSqlResult(result, 8, null);
        String placementValue = getStringFromSqlResult(result, 9, null);
        FragmentPlacement placement = placementValue == null ? null : FragmentPlacement.valueOf(placementValue);
        FragmentType type = FragmentType.fromDatabaseValue(getStringFromSqlResult(result, 10, null));
        Long imageId = getLongFromSqlResult(result, 11, null);
        String imageLinkUrl = getStringFromSqlResult(result, 12, null);
        Long lockUserId = getLongFromSqlResult(result, 13, null);
        String lockUserName = getStringFromSqlResult(result, 14, null);
        String lockKnownAs = getStringFromSqlResult(result, 15, null);
        Long lockTimeStamp = getLongFromSqlResult(result, 16, null);
        String lockSessionId = getStringFromSqlResult(result, 17, null);

		LockInfo lock = null;

		//@formatter:off		
		if (lockUserId != null) {
			lock = new LockInfo(
			        lockUserId,
			        lockUserName,
			        lockKnownAs,
			        lockTimeStamp,
			        lockSessionId);
		}
		
		return FragmentDBDTO.builder()
				.id(id)
				.year(year)
				.month(month)
				.day(day)
				.sequence(sequence)
				.text(text)
				.pageId(pageId)
                .diaryId(diaryId)
                .placement(placement)
				.type(type)
				.imageId(imageId)
				.imageLinkUrl(imageLinkUrl)
				.version(version)
				.lock(lock)
		        .build();
		//@formatter:on
	}

	@Override
	public boolean existsByImageId(Long imageId) {
		if (imageId == null) {
			return false;
		}
		return getSession().createNativeQuery(
				"select exists (select 1 from fragment where image_id = :imageId)", Boolean.class)
				.setParameter("imageId", imageId).getSingleResult();
	}

	@Override
	public Iterable<FragmentDBDTO> findAllByDate(Integer year, Integer month, Integer day) {

		// @formatter:off
		String where = new WhereBuilder()
				.add("year", year)
				.add("month", month)
				.add("day", day)
				.build();
		// @formatter:on

		return find(where + " and (placement = 'DATED' or placement is null)");
	}

	@Override
	public Iterable<FragmentDBDTO> findAllByAnnualPlacement(Long diaryId, Integer year, FragmentPlacement placement) {
		if (diaryId == null || diaryId <= 0 || year == null
				|| (placement != FragmentPlacement.PREAMBLE && placement != FragmentPlacement.POSTAMBLE)) {
			throw new IllegalArgumentException("An annual sequence requires Diary, year and annual placement");
		}
		return find("diary_id = " + diaryId + " and year = " + year
				+ " and placement = '" + placement.name() + "'");
	}

	@Override
	public int updateSequence(Long id, Long expectedVersion, BigDecimal sequence) {
		String sql = """
				update fragment
				set sequence = :sequence,
				    version = version + 1
				where id = :id
				  and version = :expectedVersion
				""";

		MutationQuery query = getSession().createNativeMutationQuery(sql);
		query.setParameter("sequence", sequence);
		query.setParameter("id", id);
		query.setParameter("expectedVersion", expectedVersion);

		int count = query.executeUpdate();
		log.info("updateSequence --> count: {}", count);
		return count;
	}

	@Override
	protected String orderBy() {
		return "ORDER BY year, month, day, sequence, id";
	}

//	@Override
//	public int updateWithMarquee(Marquee marquee) throws Exception {
//		String separator = "";
//		StringBuilder assignments = new StringBuilder();
//		List<String> fields = List.of("x", "y", "width", "height");
//		List<Object> values = new ArrayList<Object>();
//		values.add(marquee.getX());
//		values.add(marquee.getY());
//		values.add(marquee.getWidth());
//		values.add(marquee.getHeight());
//
//		for (int i = 0; i < fields.size(); i++) {
//			String field = fields.get(i);
//			Object value = values.get(i);
//			assignments.append(separator);
//			assignments.append(field).append(" = ").append(quote(value));
//			separator = ", ";
//		}
//
//		String sql = String.format("update %s set %s where %s = %s", getTable(), assignments, getKeyField(), marquee.getId().toString());
//
//		Query query = entityManager.createNativeQuery(sql);
//		int count = query.executeUpdate();
//		log.info(String.format("update --> count: %d", count));
//
//		return count;
//	}

	@Override
	public Iterable<FragmentDBDTO> findAllWithoutMarquee() {

		// @formatter:off
	    String sql = SqlBuilder.create()
	        .select("f.id, f.version, f.sequence, f.year, f.month, f.day, f.text, f.page_id, f.diary_id, f.placement, f.type, f.image_id, f.image_link_url, " +
	                "f.lock_user_id, f.lock_username, f.lock_known_as, f.lock_timestamp, f.lock_session_id")
	        .from("fragment f")
	        .leftJoin("marquee m").on("f.id = m.fragment_id")
	        .whereIsNull("m.fragment_id")
	        .orderBy("f.year, f.month, f.day, f.sequence, f.id")
	        .build();
	    // @formatter:on

		List<FragmentDBDTO> list = new ArrayList<>();
		for (Object[] result : getResultList(sql)) {
			FragmentDBDTO dto = newDTO(result);
			list.add(dto);
		}

		return list;
	}

	public Iterable<FragmentDBDTO> findAllFragmentsWithMarqueesonDate(Integer year, Integer month, Integer day) throws Exception {

		// @formatter:off
	    String sql = SqlBuilder.create()
	        .select("f.id, f.version, f.sequence, f.year, f.month, f.day, f.text, f.page_id, f.diary_id, f.placement, f.type, f.image_id, f.image_link_url, " +
	                "f.lock_user_id, f.lock_username, f.lock_known_as, f.lock_timestamp, f.lock_session_id")
	        .from("fragment f")
	        .innerJoin("marquee m").on("m.fragment_id = f.id")
	        .whereFragmentDate(year, month, day)
	        .orderBy("f.year, f.month, f.day, f.sequence, f.id")
	        .build();
	    // @formatter:on

		List<FragmentDBDTO> list = new ArrayList<>();
		for (Object[] result : getResultList(sql)) {
			FragmentDBDTO dto = newDTO(result);
			list.add(dto);
		}

		return list;
	}

	@Override
	public Iterable<FragmentDBDTO> findStaleLocks(Instant olderThan) {

		long olderThanMillis = olderThan.toEpochMilli();

		// @formatter:off
	    String sql = SqlBuilder.create()
	        .select("id, version, sequence, year, month, day, text, page_id, diary_id, placement, type, image_id, image_link_url, " +
	                "lock_user_id, lock_username, lock_known_as, lock_timestamp, lock_session_id")
	        .from("fragment")
	        .where("lock_user_id is not null")
	        .and("lock_session_id is not null")
	        .and("lock_timestamp is not null")
	        .and("lock_timestamp < " + olderThanMillis)
	        .orderBy("year, month, day, sequence, id")
	        .build();
	    // @formatter:on

		List<FragmentDBDTO> list = new ArrayList<>();
		for (Object[] result : getResultList(sql)) {
			list.add(newDTO(result));
		}

		return list;
	}
}
