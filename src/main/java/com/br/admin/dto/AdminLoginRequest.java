package com.br.admin.dto;

import jakarta.validation.constraints.NotBlank;

/** API-ADM-01 요청 */
public record AdminLoginRequest(
    @NotBlank(message = "아이디를 입력해 주세요.")
    String loginId,
    @NotBlank(message = "비밀번호를 입력해 주세요.")
    String password
) {

    /** 스프링이 요청 객체를 로그에 찍어도 비밀번호가 나가지 않게 한다. */
    @Override
    public String toString() {
        return "AdminLoginRequest[가림]";
    }
}
