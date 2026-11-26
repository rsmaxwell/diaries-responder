package com.rsmaxwell.diaries.responder.repositoryImpl;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.rsmaxwell.diaries.responder.dto.MarqueeDBDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.Marquee;
import com.rsmaxwell.diaries.responder.repository.MarqueeRepository;
import com.rsmaxwell.diaries.responder.utilities.SqlBuilder;
import com.rsmaxwell.diaries.responder.utilities.WhereBuilder;

import jakarta.persistence.EntityManager;

public class MarqueeRepositoryImpl extends AbstractCrudRepository<Marquee, MarqueeDBDTO, Long> implements MarqueeRepository {

	public MarqueeRepositoryImpl(EntityManager entityManager) {
		super(entityManager);
	}

	@Override
	public String getTable() {
		return "marquee";
	}

	@Override
	public <S extends Marquee> String getKeyValue(S entity) {
		return entity.getId().toString();
	}

	@Override
	public <S extends Marquee> void setKeyValue(S entity, Object value) {
		entity.setId((Long) value);
	}

	@Override
	public String getKeyField() {
		return "id";
	}

	@Override
	public List<String> getFields() {
		List<String> list = new ArrayList<String>();
		list.add("fragment_id");
		list.add("x");
		list.add("y");
		list.add("width");
		list.add("height");
		list.add("version");
		return list;
	}

	@Override
	public <S extends Marquee> List<Object> getValues(S entity) {
		List<Object> list = new ArrayList<Object>();
		list.add(entity.getFragment().getId());
		list.add(entity.getX());
		list.add(entity.getY());
		list.add(entity.getWidth());
		list.add(entity.getHeight());
		list.add(entity.getVersion());
		return list;
	}

	@Override
	public MarqueeDBDTO newDTO(Object[] result) {
		Long id = getLongFromSqlResult(result, 0, null);
		Long fragmentId = getLongFromSqlResult(result, 1, null);
		Double x = getDoubleFromSqlResult(result, 2, null);
		Double y = getDoubleFromSqlResult(result, 3, null);
		Double width = getDoubleFromSqlResult(result, 4, null);
		Double height = getDoubleFromSqlResult(result, 5, null);
		Long version = getLongFromSqlResult(result, 6, null);

		//@formatter:off
		return MarqueeDBDTO.builder()
				.id(id)
				.fragmentId(fragmentId)
				.x(x)
				.y(y)
				.width(width)
				.height(height)
				.version(version)
				.build();
		//@formatter:on		
	}

	@Override
	public Iterable<MarqueeDBDTO> findAllByFragment(Fragment fragment) {

		// @formatter:off
		String where = new WhereBuilder()
				.add("fragment_id", fragment.getId())
				.build();
		// @formatter:on

		return find(where);
	}

	@Override
	public Optional<MarqueeDBDTO> findByFragmentId(Long id) {

		// @formatter:off
		String where = new WhereBuilder()
				.add("fragment_id", id)
				.build();
		// @formatter:on

		List<MarqueeDBDTO> list = new ArrayList<MarqueeDBDTO>();
		for (MarqueeDBDTO dto : find(where)) {
			list.add(dto);
		}

		return singleItem(list);
	}

	@Override
	public Iterable<MarqueeDBDTO> findAllByPage(Long pageId) {

		// @formatter:off
		String where = "fragment_id IN (SELECT id FROM fragment WHERE page_id = " + pageId + ")";
		// @formatter:on

		return find(where);
	}

	@Override
	public Optional<MarqueeDBDTO> findByFragment(Fragment fragment) {

		SqlBuilder builder = new SqlBuilder();
		builder.select(getKeyField());
		for (String field : getFields()) {
			builder.select(field);
		}
		// @formatter:off		
		String sql = builder
				.from("marquee")
				.where("fragment_id = " + fragment.getId())
				.build();
		// @formatter:on

		List<MarqueeDBDTO> list = new ArrayList<MarqueeDBDTO>();
		for (Object[] result : getResultList(sql.toString())) {
			MarqueeDBDTO dto = newDTO(result);
			list.add(dto);
		}

		return singleItem(list);
	}
}
