package com.rsmaxwell.diaries.responder.handlers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Utilities;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;
import jakarta.persistence.EntityManager;

/**
 * 0085-FEAT: the previous or next dated Fragment in date order (year, month, day, sequence,
 * then id), for the Editor's &lt; and &gt; navigation buttons. The Editor only receives the
 * Fragments of the day it shows, so it asks here. Read-only.
 *
 * <p>Arguments: {@code id} (the current Fragment) and {@code direction} ("previous" or "next").
 * Reply: {@code {"fragment": {"id", "pageId", "diaryId", "year", "month", "day"}}}, or
 * {@code {"fragment": null}} when there is none in that direction (or the Fragment is not a
 * dated one). Only Fragments on a Page with a complete date are considered.
 */
public class GetAdjacentFragment extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(GetAdjacentFragment.class);

	private static final String COLUMNS = "select f.id, f.page_id, p.diary_id, f.year, f.month, f.day"
			+ " from fragment f join page p on p.id = f.page_id";
	private static final String DATED = " (f.placement = 'DATED' or f.placement is null)"
			+ " and f.year is not null and f.month is not null and f.day is not null";
	static final String NEXT_SQL = COLUMNS + " where" + DATED
			+ " and (f.year, f.month, f.day, f.sequence, f.id) > (:year, :month, :day, :sequence, :id)"
			+ " order by f.year, f.month, f.day, f.sequence, f.id limit 1";
	static final String PREVIOUS_SQL = COLUMNS + " where" + DATED
			+ " and (f.year, f.month, f.day, f.sequence, f.id) < (:year, :month, :day, :sequence, :id)"
			+ " order by f.year desc, f.month desc, f.day desc, f.sequence desc, f.id desc limit 1";
	private static final String CURRENT_SQL = "select f.year, f.month, f.day, f.sequence from fragment f"
			+ " where f.id = :id and f.page_id is not null and" + DATED;

	/** "previous" or "next"; anything else is a bad request. */
	static boolean isNext(String direction) throws RpcStatusException {
		if ("next".equals(direction)) return true;
		if ("previous".equals(direction)) return false;
		throw RpcStatusException.badRequest(DiariesReasons.FIELD_INVALID, "direction");
	}

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		Long id = Utilities.getLong(args, "id");
		boolean next = isNext(Utilities.getString(args, "direction"));

		String accessToken = Authorization.getAccessToken(userProperties);
		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", accessToken);
		Authorization.checkActive(claims);
		Authorization.checkRoleAtLeast(claims, Role.READER);

		EntityManager em = context.getEntityManager();

		List<?> current = em.createNativeQuery(CURRENT_SQL).setParameter("id", id).getResultList();
		Map<String, Object> reply = new LinkedHashMap<>();
		reply.put("fragment", null);
		if (current.isEmpty()) {
			log.info("GetAdjacentFragment: fragment {} is not a dated fragment on a page", id);
			return Response.success(reply);
		}
		Object[] c = (Object[]) current.get(0);

		List<?> rows = em.createNativeQuery(next ? NEXT_SQL : PREVIOUS_SQL)
				.setParameter("year", c[0])
				.setParameter("month", c[1])
				.setParameter("day", c[2])
				.setParameter("sequence", c[3])
				.setParameter("id", id)
				.getResultList();
		if (!rows.isEmpty()) {
			Object[] r = (Object[]) rows.get(0);
			Map<String, Object> fragment = new LinkedHashMap<>();
			fragment.put("id", number(r[0]));
			fragment.put("pageId", number(r[1]));
			fragment.put("diaryId", number(r[2]));
			fragment.put("year", number(r[3]));
			fragment.put("month", number(r[4]));
			fragment.put("day", number(r[5]));
			reply.put("fragment", fragment);
		}
		log.info("GetAdjacentFragment: {} of {} is {}", next ? "next" : "previous", id, reply.get("fragment"));
		return Response.success(reply);
	}

	private static Long number(Object value) {
		return value == null ? null : ((Number) value).longValue();
	}
}
