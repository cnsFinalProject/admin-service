package com.br.admin.dto;

import java.time.Instant;

/** 명세 공통 데이터 정의의 TokenPair */
public record TokenPair(
    String accessToken,
    Instant accessTokenExpiresAt,
    String refreshToken,
    Instant refreshTokenExpiresAt
) {

    /** 스프링이 응답 객체를 로그에 찍어도 토큰이 나가지 않게 한다. */
    @Override
    public String toString() {
        return "TokenPair[가림]";
    }
}
