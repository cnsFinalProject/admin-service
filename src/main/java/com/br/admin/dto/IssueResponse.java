package com.br.admin.dto;

import java.time.Instant;

/**
 * 공통 데이터 정의 Issue. 관리자 확인 필요 건
 *
 * @param targetId   송금이면 transferId, 문서면 documentId
 * @param requestNo  송금일 때만 있다
 * @param docNo      문서일 때만 있다
 * @param contractId 문서일 때만 있다
 * @param since      멈추기 시작한 시각
 */
public record IssueResponse(
    String issueId,
    IssueType type,
    IssueKind issueKind,
    long targetId,
    String requestNo,
    String docNo,
    Long contractId,
    String status,
    String reason,
    Instant since,
    Long elapsedSeconds
) {
}
