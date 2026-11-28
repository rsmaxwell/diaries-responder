package com.rsmaxwell.diaries.responder.dto;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;

class FragmentAnnualTopicTest {
    @Test void preambleAndEpilogueUseYearSpecificTopic() throws Exception {
        for (var placement: List.of(FragmentPlacement.PREAMBLE, FragmentPlacement.EPILOGUE)) {
            var dto = new FragmentPublishDTO();
            dto.setId(17L); dto.setVersion(1L);
            dto.setYear(1832); dto.setMonth(null); dto.setDay(null);
            dto.setDiaryId(null); dto.setPlacement(placement);
            String annual = "diaries/years/1832/"+placement.name().toLowerCase(java.util.Locale.ROOT)+"/17";
            assertEquals(List.of("diaries/fragments/17",annual),dto.getTopics());
            var map = new ConcurrentHashMap<String,String>();
            dto.publish(map);
            assertEquals(2,map.size());
            assertTrue(map.containsKey(annual));
            dto.remove(map);
            assertTrue(map.isEmpty());
        }
    }
    @Test void datedUsesDateAliasAndRejectsIncompleteAnnualIdentity() {
        var dto = new FragmentPublishDTO();
        dto.setId(17L); dto.setYear(1832); dto.setMonth(6); dto.setDay(27);
        dto.setPlacement(FragmentPlacement.DATED);
        assertEquals(List.of("diaries/fragments/17","diaries/dates/1832/6/27/17"),dto.getTopics());
        dto.setPlacement(FragmentPlacement.PREAMBLE);
        assertThrows(IllegalStateException.class,dto::getTopics);
    }
}
