package com.br.admin.dto;

import java.util.Objects;

/** API-ADM-11 응답 */
public record MemberDetailResponse(MemberResponse member) {

    public MemberDetailResponse {
        Objects.requireNonNull(member);
    }
}
