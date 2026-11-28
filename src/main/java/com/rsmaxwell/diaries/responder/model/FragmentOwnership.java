package com.rsmaxwell.diaries.responder.model;

/** Structural ownership contract for the calendar-year migration. */
public final class FragmentOwnership {
    private FragmentOwnership() { }

    public static void requireValid(FragmentPlacement placement, Long pageId, Long diaryId,
                                    Integer year, Integer month, Integer day, Long marqueeId) {
        if (placement == null || year == null || year < 1 || year > 9999) {
            throw new IllegalArgumentException("Fragment requires placement and valid year");
        }
        switch (placement) {
            case DATED -> {
                if (pageId == null || pageId <= 0 || diaryId == null || diaryId <= 0
                        || month == null || day == null) {
                    throw new IllegalArgumentException("DATED Fragment requires Page, Diary and date");
                }
                java.time.LocalDate.of(year, month, day);
            }
            case PREAMBLE, EPILOGUE -> {
                if (pageId != null || diaryId != null || marqueeId != null || month != null || day != null) {
                    throw new IllegalArgumentException("Annual Fragment must be owned solely by calendar year");
                }
            }
        }
    }
}
