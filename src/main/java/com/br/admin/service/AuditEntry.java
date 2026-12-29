package com.br.admin.service;

import com.br.admin.entity.AuditAction;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 남길 활동 하나. 행위마다 있는 메서드로만 만들어, 명세에 정한 값만 남는다(F-ADM-07).
 * 검색어 원문을 받는 자리가 없다. 검색은 쓴 조건의 이름만 남긴다.
 */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class AuditEntry {

    /** 특정 대상이 없는 목록 조회와 없는 요청번호의 대상 ID */
    private static final String LIST = "LIST";

    private final long operatorId;
    private final AuditAction action;
    private final String targetId;
    /** 상세 내용(dtl_cn)에 넣을 값. traceId는 저장할 때 더한다. */
    private final Map<String, Object> detail;
    /** 재반환을 요청한 이유. 나머지는 null */
    private final String reason;

    /** 계약 목록에서 쓴 조건(API-ADM-04) */
    @Getter
    @RequiredArgsConstructor
    public enum ContractFilter {
        CONTRACT_NO("contractNo"),
        STATUS("status"),
        FROM("from"),
        TO("to");

        private final String fieldName;
    }

    /** 상세 조회의 결과. PARTIAL은 계약 상세에서 회차만 받지 못한 때다. */
    public enum ViewResult {
        FOUND,
        NOT_FOUND,
        PARTIAL
    }

    /** 재반환이 접수되지 않았거나(FAILED) 접수됐는지 모르는(UNKNOWN) 원인 */
    @RequiredArgsConstructor
    public enum ReturnRetryCause {
        INVALID_STATE(AuditAction.RETURN_RETRY_FAILED),
        TRADE_503(AuditAction.RETURN_RETRY_FAILED),
        CONNECT_FAILED(AuditAction.RETURN_RETRY_FAILED),
        TIMEOUT(AuditAction.RETURN_RETRY_UNKNOWN),
        TRADE_500(AuditAction.RETURN_RETRY_UNKNOWN);

        private final AuditAction action;
    }

    /** API-ADM-03. 결과가 0건이어도 남긴다. */
    public static AuditEntry memberSearch(long operatorId, boolean found) {
        return search(operatorId, AuditAction.MEMBER_SEARCH, List.of("q"), found);
    }

    /** API-ADM-11 */
    public static AuditEntry memberView(long operatorId, long userId, boolean found) {
        return view(operatorId, AuditAction.MEMBER_VIEW, String.valueOf(userId), found(found));
    }

    /** API-ADM-04. 결과가 0건이어도 남긴다. */
    public static AuditEntry contractSearch(long operatorId, Collection<ContractFilter> used, boolean found) {
        List<String> names = used.stream().distinct().sorted().map(ContractFilter::getFieldName).toList();
        return search(operatorId, AuditAction.CONTRACT_SEARCH, names, found);
    }

    /** API-ADM-12 */
    public static AuditEntry contractView(long operatorId, long contractId, ViewResult result) {
        return view(operatorId, AuditAction.CONTRACT_VIEW, String.valueOf(contractId), result);
    }

    /**
     * API-ADM-05. 거래를 찾았을 때
     * TODO(결정필요): 대상 ID를 요청번호로 둘지. INT-TR-05 응답에 transferId가 없어 요청번호를 쓴다
     *
     * @param requestNo trade가 돌려준 요청번호. 운영자가 입력한 값을 넣지 않는다
     */
    public static AuditEntry transferFound(long operatorId, String requestNo) {
        return view(operatorId, AuditAction.TRANSFER_VIEW, requestNo, ViewResult.FOUND);
    }

    /** API-ADM-05. 없는 요청번호일 때. 입력한 값은 남기지 않는다. */
    public static AuditEntry transferNotFound(long operatorId) {
        return view(operatorId, AuditAction.TRANSFER_VIEW, LIST, ViewResult.NOT_FOUND);
    }

    /** API-ADM-13. trade를 부르기 전에 남긴다. */
    public static AuditEntry returnRetryRequested(long operatorId, long transferId, String reason) {
        return returnRetry(operatorId, AuditAction.RETURN_RETRY_REQUESTED, transferId, Map.of(), reason);
    }

    /** API-ADM-13. trade가 202로 답했을 때 */
    public static AuditEntry returnRetryAccepted(long operatorId, long transferId) {
        return returnRetry(operatorId, AuditAction.RETURN_RETRY_ACCEPTED, transferId, Map.of(), null);
    }

    /** API-ADM-13. 접수되지 않았거나 접수됐는지 모를 때. 행위 코드는 원인이 정한다. */
    public static AuditEntry returnRetryNotAccepted(long operatorId, long transferId, ReturnRetryCause cause) {
        return returnRetry(operatorId, cause.action, transferId, Map.of("cause", cause.name()), null);
    }

    private static AuditEntry search(long operatorId, AuditAction action, List<String> filters, boolean found) {
        return new AuditEntry(operatorId, action, LIST, Map.of("filters", filters, "result", found(found).name()), null);
    }

    private static AuditEntry view(long operatorId, AuditAction action, String targetId, ViewResult result) {
        return new AuditEntry(operatorId, action, targetId, Map.of("result", result.name()), null);
    }

    private static AuditEntry returnRetry(
        long operatorId, AuditAction action, long transferId, Map<String, Object> detail, String reason
    ) {
        return new AuditEntry(operatorId, action, String.valueOf(transferId), detail, reason);
    }

    private static ViewResult found(boolean found) {
        return found ? ViewResult.FOUND : ViewResult.NOT_FOUND;
    }
}
