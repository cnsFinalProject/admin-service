package com.br.admin.service;

import com.br.admin.client.TradeClient;
import com.br.admin.dto.IssueKind;
import com.br.admin.dto.IssueListResponse;
import com.br.admin.dto.IssueResponse;
import com.br.admin.dto.IssueType;
import com.br.admin.dto.TransferIssueListResponse;
import com.br.admin.dto.TransferIssueListResponse.Kind;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 처리 이상 건 조회(F-ADM-06). 답하지 않은 서비스의 종류는 0건으로 바꾸지 않고 조회 불가로 알린다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class IssueService {

    private static final String TRADE = "trade";
    private static final String DOCUMENT = "document";

    private final TradeClient tradeClient;
    private final Clock clock;

    /**
     * API-ADM-06
     *
     * @param type null이면 전체. 고른 구분을 맡은 서비스만 부르고, 부르지 않은 서비스는 조회 불가에 넣지 않는다
     */
    public IssueListResponse getIssues(IssueType type) {
        List<IssueResponse> items = new ArrayList<>();
        List<String> unavailable = new ArrayList<>();
        if (type != IssueType.DOCUMENT) {
            try {
                items.addAll(getTransferIssues(type));
            } catch (RuntimeException e) {
                // 답이 없거나 읽을 수 없는 답. 예외 문구에 호출 주소와 응답 내용이 들어 있을 수 있어 종류만 남긴다
                log.error("이상 건을 trade에서 받지 못함: {} {}", e.getClass().getSimpleName(),
                    e.getCause() == null ? "" : e.getCause().getClass().getSimpleName());
                unavailable.add(TRADE);
            }
        }
        if (type == null || type == IssueType.DOCUMENT) {
            // TODO: INT-DOC-03(문서 PDF 실패 목록)이 document에 생기면 여기서 부른다. 그때까지 문서는 늘 조회 불가다
            unavailable.add(DOCUMENT);
        }
        return new IssueListResponse(items, items.size(), unavailable, clock.instant());
    }

    private List<IssueResponse> getTransferIssues(IssueType type) {
        return tradeClient.getTransferIssues().items().stream()
            .map(IssueService::toIssue)
            .filter(issue -> type == null || issue.type() == type)
            .toList();
    }

    /** 꼭 있어야 하는 칸이 비면 약속과 다른 답이라 목록 전체를 조회 불가로 본다. */
    private static IssueResponse toIssue(TransferIssueListResponse.Item item) {
        IssueType type = switch (Objects.requireNonNull(item.kind())) {
            case Kind.DISBURSE -> IssueType.TRANSFER;
            case Kind.REPAY -> IssueType.REPAYMENT;
        };
        IssueKind issueKind = Objects.requireNonNull(item.type());
        long transferId = Objects.requireNonNull(item.transferId());
        // TODO(결정필요): issueId의 형식과 status의 값이 명세에 없다. 관리자 웹은 issueId를 줄 구분에만 쓰고 status는 보이지 않는다
        return new IssueResponse(type + "-" + transferId, type, issueKind, transferId,
            Objects.requireNonNull(item.requestNo()), null, null,
            issueKind == IssueKind.RETURN_HELD ? "RETURN_HELD" : "CONFIRMING",
            Objects.requireNonNull(item.reason()), item.since(), item.elapsedSeconds());
    }
}
