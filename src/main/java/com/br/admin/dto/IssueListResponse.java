package com.br.admin.dto;

import java.time.Instant;
import java.util.List;

/**
 * API-ADM-06 응답
 *
 * @param totalCount  받은 건수. unavailable이 있으면 그 서비스의 건은 들어 있지 않다
 * @param unavailable 답하지 않은 서비스 이름(trade, document). 그 종류는 0건이 아니라 조회 불가다
 */
public record IssueListResponse(List<IssueResponse> items, int totalCount, List<String> unavailable, Instant asOf) {
}
