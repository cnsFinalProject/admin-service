package com.br.admin.client;

import com.br.admin.dto.TransferReturnRetryRequest;
import feign.Response;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * trade-service의 재반환(INT-TR-08).
 * common은 500과 503을 같은 오류로 바꾸는데 재반환은 둘을 나눠야 해서, 오류로 바꾸지 않은 응답을 그대로 받는다.
 */
@FeignClient(name = "trade-service", contextId = "tradeReturnRetryClient", url = "${br.trade.base-url}")
public interface TradeReturnRetryClient {

    /** 접수하면 본문 없는 202. 부른 쪽이 응답을 닫는다. */
    @PostMapping("/internal/transfers/{transferId}/return-retry")
    Response retryReturn(@PathVariable("transferId") long transferId, @RequestBody TransferReturnRetryRequest request);
}
