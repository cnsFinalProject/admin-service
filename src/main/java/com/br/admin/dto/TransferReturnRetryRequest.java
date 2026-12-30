package com.br.admin.dto;

/** INT-TR-08 요청 본문. 이유는 보내지 않고 활동 기록에만 남긴다. */
public record TransferReturnRetryRequest(long operatorId) {
}
