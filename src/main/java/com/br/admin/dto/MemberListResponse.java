package com.br.admin.dto;

import java.util.List;
import java.util.Objects;

/** API-ADM-03 응답. 정확히 맞는 회원만 있어 0건 또는 1건이다. */
public record MemberListResponse(List<MemberSummaryResponse> items) {

    public MemberListResponse {
        // user의 답에 items가 없으면 0건으로 보지 않고 실패로 끝낸다
        Objects.requireNonNull(items);
    }
}
