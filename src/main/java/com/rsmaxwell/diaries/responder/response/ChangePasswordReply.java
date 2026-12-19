package com.rsmaxwell.diaries.responder.response;

/** 0086-FEAT: new tokens for the session that changed its password. */
public record ChangePasswordReply(
        String accessToken,
        String refreshToken,
        Integer refreshPeriod) {
}
