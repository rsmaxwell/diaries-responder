package com.rsmaxwell.diaries.responder.model;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.dto.MarqueePublishDTO;
import com.rsmaxwell.diaries.responder.repositoryImpl.MarqueeRepositoryImpl;
import org.junit.jupiter.api.Test;

class MarqueeOwnerContractTest {
    @Test void pageIsAlwaysDerivedAndWirePayloadKeepsItsPageId() throws Exception {
        Diary diary = new Diary(); diary.setId(1L);
        Page page = new Page(); page.setId(692L); page.setDiary(diary);
        Fragment owner = Fragment.builder().id(88L).page(page)
                .type(FragmentType.TEXT).placement(FragmentPlacement.DATED)
                .year(1828).month(3).day(23).sequence(BigDecimal.ONE).text("text").build();
        Marquee marquee = Marquee.builder().id(2272L).version(1L).fragment(owner)
                .x(1d).y(2d).width(40d).height(50d).build();
        assertSame(page, marquee.getPage());
        var dto = new MarqueePublishDTO(marquee);
        var json = new ObjectMapper().readTree(dto.toJson());
        assertEquals(692L, json.get("pageId").longValue());
        assertEquals(88L, json.get("fragmentId").longValue());
        var topics = new java.util.concurrent.ConcurrentHashMap<String, String>();
        dto.publish(topics, diary.getId());
        assertEquals(java.util.Set.of("diaries/diaries/1/692/2272", "diaries/marquees/2272"), topics.keySet());
        Page moved = new Page(); moved.setId(693L); moved.setDiary(diary);
        owner.setPage(moved);
        assertSame(moved, marquee.getPage());
        assertEquals(693L, new MarqueePublishDTO(marquee).getPageId());
    }

    @Test void repositoryDoesNotPersistDuplicatePageColumn() {
        var repository = new MarqueeRepositoryImpl(null);
        assertFalse(repository.getFields().contains("page_id"));
        assertEquals(6, repository.getFields().size());
    }
}
