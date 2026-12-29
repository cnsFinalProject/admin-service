package com.br.admin.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 활동 기록의 행위 코드(act_cd). 명세 코드 정의 「관리자 활동 기록」의 9개다. */
@Getter
@RequiredArgsConstructor
public enum AuditAction {

    MEMBER_SEARCH(AuditTargetType.MEMBER),
    MEMBER_VIEW(AuditTargetType.MEMBER),
    CONTRACT_SEARCH(AuditTargetType.CONTRACT),
    CONTRACT_VIEW(AuditTargetType.CONTRACT),
    TRANSFER_VIEW(AuditTargetType.TRANSFER),
    /** trade를 부르기 전 */
    RETURN_RETRY_REQUESTED(AuditTargetType.TRANSFER),
    RETURN_RETRY_ACCEPTED(AuditTargetType.TRANSFER),
    /** 접수되지 않은 것이 확실할 때 */
    RETURN_RETRY_FAILED(AuditTargetType.TRANSFER),
    /** 접수됐는지 모를 때. 실패로 보지 않는다. */
    RETURN_RETRY_UNKNOWN(AuditTargetType.TRANSFER);

    private final AuditTargetType targetType;
}
