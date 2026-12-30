package com.br.admin.dto;

/** 확인이 필요한 까닭(공통 데이터 정의 Issue.issueKind) */
public enum IssueKind {
    /** 30분 넘게 확인 중 */
    DELAYED,
    /** 반환 보류. 재반환(API-ADM-13)할 수 있는 것은 이 종류뿐이다 */
    RETURN_HELD,
    /** 은행 점검 대기 */
    BANK_MAINTENANCE_WAIT,
    /** 문서 PDF 생성 실패 */
    DOCUMENT_FAILED
}
