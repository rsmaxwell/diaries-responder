package com.rsmaxwell.diaries.responder.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

/** 0090-CHG: a stale version is refused with both versions as numbers; never a null insert. */
class BaseVersionInsertsTest {

	@Test
	void staleVersionSendsBothVersionsAsNumbers() {
		Diary mine = Diary.builder().name("a").sequence(BigDecimal.ONE).version(3L).build();
		Diary current = Diary.builder().name("a").sequence(BigDecimal.ONE).version(5L).build();
		RpcStatusException e = assertThrows(RpcStatusException.class, () -> mine.checkAndIncrementVersion(current));
		assertEquals("staleVersion", e.getReason());
		assertEquals(List.of(3L, 5L), e.getInserts());
	}

	@Test
	void aMissingVersionIsAMissingArgumentNotANullInsert() {
		Diary mine = Diary.builder().name("a").sequence(BigDecimal.ONE).version(3L).build();
		Diary current = Diary.builder().name("a").sequence(BigDecimal.ONE).version(null).build();
		RpcStatusException e = assertThrows(RpcStatusException.class, () -> mine.checkAndIncrementVersion(current));
		assertEquals("argumentMissing", e.getReason());
		assertEquals(List.of("version"), e.getInserts());
	}

	@Test
	void matchingVersionsAreIncremented() throws Exception {
		Diary mine = Diary.builder().name("a").sequence(BigDecimal.ONE).version(3L).build();
		mine.checkAndIncrementVersion(Diary.builder().name("a").sequence(BigDecimal.ONE).version(3L).build());
		assertEquals(4L, mine.getVersion());
	}
}
