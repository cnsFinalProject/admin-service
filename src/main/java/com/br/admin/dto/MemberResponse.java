package com.br.admin.dto;

import java.time.Instant;

/**
 * API-ADM-11 member. user가 가린 값만 준다(INT-USR-06).
 *
 * @param signupStep       가입 대기(PENDING)가 아니면 null
 * @param pendingExpiresAt 가입 대기(PENDING)가 아니면 null
 */
public record MemberResponse(
    long userId,
    String loginIdMasked,
    String nameMasked,
    String phoneMasked,
    String status,
    boolean identityVerified,
    boolean primaryAccountSet,
    boolean pinLocked,
    String signupStep,
    Instant pendingExpiresAt,
    Instant createdAt
) {
}
