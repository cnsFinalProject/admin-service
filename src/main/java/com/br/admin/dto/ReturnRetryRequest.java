package com.br.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** API-ADM-13 요청 본문. 이유의 앞뒤 빈칸은 지운다. */
public record ReturnRetryRequest(
    @NotBlank(message = "재반환하는 이유를 입력해 주세요.")
    @Size(max = 200, message = "이유는 200자까지 입력할 수 있어요.")
    String reason
) {

    public ReturnRetryRequest {
        reason = reason == null ? null : reason.strip();
    }
}
