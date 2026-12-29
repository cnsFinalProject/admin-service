package com.br.admin.dto;

import java.time.Instant;

/**
 * API-ADM-03 items[] 하나. user가 가린 값만 준다(INT-USR-06).
 * 여기 없는 값은 user가 보내도 버려져 관리자 웹으로 나가지 않는다. 탈퇴, 가입 만료 회원은 가린 값이 null일 수 있다.
 */
public record MemberSummaryResponse(
    long userId,
    String loginIdMasked,
    String nameMasked,
    String phoneMasked,
    String status,
    boolean identityVerified,
    boolean primaryAccountSet,
    Instant createdAt
) {
}
