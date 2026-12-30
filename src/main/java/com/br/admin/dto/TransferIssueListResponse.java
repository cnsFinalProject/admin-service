package com.br.admin.dto;

import java.time.Instant;
import java.util.List;

/** INT-TR-06 응답 */
public record TransferIssueListResponse(List<Item> items) {

    /**
     * @param type 은행 점검 대기(BANK_MAINTENANCE_WAIT)는 trade가 아직 주지 않는다
     * @param kind 대여 송금(DISBURSE), 갚기(REPAY)
     */
    public record Item(
        IssueKind type, Long transferId, String requestNo, Kind kind, Instant since, Long elapsedSeconds, String reason
    ) {
    }

    public enum Kind {
        DISBURSE,
        REPAY
    }
}
