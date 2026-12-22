package com.rsmaxwell.diaries.responder.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.mqtt.rpc.common.Status;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

/** 0085-FEAT: previous/next Fragment in date order for the Editor's navigation. */
class GetAdjacentFragmentTest {

	@Test
	void directionIsPreviousOrNext() throws Exception {
		assertTrue(GetAdjacentFragment.isNext("next"));
		assertFalse(GetAdjacentFragment.isNext("previous"));
		RpcStatusException e = assertThrows(RpcStatusException.class, () -> GetAdjacentFragment.isNext("sideways"));
		assertEquals(Status.of(400, "fieldInvalid", "direction"), e.getStatus());
	}

	@Test
	void argumentsAreCheckedBeforeTheContextIsUsed() {
		Map<String, Object> args = new HashMap<>();
		args.put("direction", "next");
		RpcStatusException e = assertThrows(RpcStatusException.class,
				() -> new GetAdjacentFragment().handleRequest(null, args, List.of()));
		assertEquals(400, e.getStatus().code());

		args.put("id", 5L);
		args.put("direction", "up");
		e = assertThrows(RpcStatusException.class, () -> new GetAdjacentFragment().handleRequest(null, args, List.of()));
		assertEquals(Status.of(400, "fieldInvalid", "direction"), e.getStatus());
	}

	@Test
	void ordersByDateThenSequenceThenIdInEachDirection() {
		assertTrue(GetAdjacentFragment.NEXT_SQL.contains("> (:year, :month, :day, :sequence, :id)"));
		assertTrue(GetAdjacentFragment.NEXT_SQL.endsWith("order by f.year, f.month, f.day, f.sequence, f.id limit 1"));
		assertTrue(GetAdjacentFragment.PREVIOUS_SQL.contains("< (:year, :month, :day, :sequence, :id)"));
		assertTrue(GetAdjacentFragment.PREVIOUS_SQL.endsWith(
				"order by f.year desc, f.month desc, f.day desc, f.sequence desc, f.id desc limit 1"));
	}
}
