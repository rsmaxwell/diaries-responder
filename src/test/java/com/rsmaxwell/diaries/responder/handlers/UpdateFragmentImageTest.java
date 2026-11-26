package com.rsmaxwell.diaries.responder.handlers;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import com.rsmaxwell.diaries.responder.model.*;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

class UpdateFragmentImageTest {
    Fragment fragment(FragmentType type, Long imageId) {
        return Fragment.builder().type(type).persistedPageId(22L).persistedImageId(imageId)
                .year(1830).month(3).day(8).sequence(BigDecimal.ONE).text("Text").build();
    }
    final DiaryContext context = new DiaryContext() {
        @Override public Image lockImageForFragmentWrite(Long id) {
            if (id == null) return null;
            if (id == 999) throw new IllegalArgumentException("not found");
            return Image.builder().id(id).build();
        }
    };
    @Test void imageSelectionWorksWithoutDeploymentGates() throws Exception {
        context.setConfig(null);
        var selected=fragment(FragmentType.IMAGE,91L);
        UpdateFragment.applyImageSelection(context,Map.of(),selected);
        assertEquals(91L,selected.getImageId());
        UpdateFragment.applyImageSelection(context,Map.of("imageId",92),selected);
        assertEquals(92L,selected.getImageId());
        Map<String,Object> clear=new HashMap<>();clear.put("imageId",null);
        UpdateFragment.applyImageSelection(context,clear,selected);
        assertNull(selected.getImageId());
    }
    @Test void absentPreservesNullClearsAndValueReplaces() throws Exception {
        var f=fragment(FragmentType.IMAGE,91L);
        UpdateFragment.applyImageSelection(context,Map.of(),f);assertEquals(91L,f.getImageId());
        UpdateFragment.applyImageSelection(context,Map.of("imageId",92L),f);assertEquals(92L,f.getImageId());
        Map<String,Object> clear=new HashMap<>();clear.put("imageId",null);
        UpdateFragment.applyImageSelection(context,clear,f);assertNull(f.getImageId());
        UpdateFragment.applyImageSelection(context,Map.of("imageId",91L),f);assertEquals(91L,f.getImageId());
    }
    @Test void marqueeAndLegacyNullCannotAcquireImages() throws Exception {
        for(var type:new FragmentType[]{FragmentType.TEXT,null}) {
            var f=fragment(type,null);
            UpdateFragment.applyImageSelection(context,Map.of(),f);
            Map<String,Object> clear=new HashMap<>();clear.put("imageId",null);
            UpdateFragment.applyImageSelection(context,clear,f);
            assertThrows(RpcStatusException.class,()->UpdateFragment.applyImageSelection(context,Map.of("imageId",91),f));
        }
    }
    @Test void invalidOrMissingImagesAreControlledFailures() {
        var f=fragment(FragmentType.IMAGE,91L);
        for(Object id:List.of(-1,0,1.5,"bad",true,999L,"9223372036854775808")) {
            var error=assertThrows(RpcStatusException.class,()->UpdateFragment.applyImageSelection(context,Map.of("imageId",id),f));
            assertEquals(400,error.getStatus().code());assertEquals(91L,f.getImageId());
        }
    }
    @Test void identityKeysMayConfirmButCannotChangeOwnership() throws Exception {
        var f=fragment(FragmentType.IMAGE,91L);
        UpdateFragment.requireUnchangedIdentity(Map.of("pageId",22,"type","IMAGE"),f);
        for(var args:List.of(Map.<String,Object>of("pageId",23),Map.<String,Object>of("type","TEXT"),Map.<String,Object>of("pageId",22.5)))
            assertThrows(RpcStatusException.class,()->UpdateFragment.requireUnchangedIdentity(args,f));
        Map<String,Object> clear=new HashMap<>();clear.put("type",null);
        assertThrows(RpcStatusException.class,()->UpdateFragment.requireUnchangedIdentity(clear,f));
    }
    @Test void annualIdentityMayBeConfirmedButNotSilentlyReassigned() throws Exception {
        var f=Fragment.builder().id(901L).type(FragmentType.TEXT)
                .placement(FragmentPlacement.PREAMBLE).persistedDiaryId(4L)
                .year(1832).month(1).day(1).sequence(BigDecimal.ONE).text("Introduction").build();
        UpdateFragment.requireUnchangedIdentity(Map.of("diaryId",4,"placement","PREAMBLE","year",1832),f);
        assertThrows(RpcStatusException.class,()->UpdateFragment.requireUnchangedIdentity(Map.of("diaryId",5),f));
        assertThrows(RpcStatusException.class,()->UpdateFragment.requireUnchangedIdentity(Map.of("placement","DATED"),f));
        assertThrows(RpcStatusException.class,()->UpdateFragment.requireUnchangedIdentity(Map.of("year",1833),f));
        assertThrows(RpcStatusException.class,()->UpdateFragment.requireUnchangedIdentity(Map.of("pageId",972),f));
    }

}
