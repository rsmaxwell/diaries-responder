package com.rsmaxwell.diaries.responder.migration.migration0028;

/** In-place conversion only: all 71 approved sources have one image, no split. */
public record PlannedRow(long fragmentId, String date, String sequence, long originalVersion,
        String originalHtmlSha256, String postHtmlSha256, long imageId, long destinationPage,
        Long marqueeId, String newText, String imageLink, String inputIdentity) { }
