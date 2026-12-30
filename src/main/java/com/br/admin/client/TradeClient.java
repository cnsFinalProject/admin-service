package com.br.admin.client;

import com.br.admin.dto.TransferIssueListResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

/** trade-service의 관리자용 조회 */
@FeignClient(name = "trade-service", contextId = "tradeClient", url = "${br.trade.base-url}")
public interface TradeClient {

    /** INT-TR-06. since를 주지 않으면 전체를 준다. */
    @GetMapping("/internal/admin/transfers/issues")
    TransferIssueListResponse getTransferIssues();
}
