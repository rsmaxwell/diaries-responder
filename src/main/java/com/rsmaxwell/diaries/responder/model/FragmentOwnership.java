package com.rsmaxwell.diaries.responder.model;

/** Pure structural validation, also usable before persistence. */
public final class FragmentOwnership {
    private FragmentOwnership() { }

    public static void requireValid(FragmentPlacement placement, Long pageId, Long diaryId,
                                    Integer year, Long marqueeId) {
        if (placement == null || diaryId == null || diaryId <= 0 || year == null) {
            throw new IllegalArgumentException("Fragment requires placement, Diary and year");
        }
        switch (placement) {
            case DATED -> {
                if (pageId == null || pageId <= 0) {
                    throw new IllegalArgumentException("DATED Fragment must have a Page");
                }
            }
            case PREAMBLE, POSTAMBLE -> {
                if (pageId != null || marqueeId != null) {
                    throw new IllegalArgumentException("Year-level Fragment must not have a Page or Marquee");
                }
            }
        }
    }
}
