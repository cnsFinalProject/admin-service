package com.br.admin.dto;

import jakarta.validation.constraints.NotBlank;

/** API-ADM-09 요청 */
public record AdminTokenRefreshRequest(
    @NotBlank(message = "갱신 토큰을 입력해 주세요.")
    String refreshToken
) {

    /** 스프링이 요청 객체를 로그에 찍어도 토큰이 나가지 않게 한다. */
    @Override
    public String toString() {
        return "AdminTokenRefreshRequest[가림]";
    }
}
