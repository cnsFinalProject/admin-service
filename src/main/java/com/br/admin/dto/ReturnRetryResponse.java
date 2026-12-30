package com.br.admin.dto;

/** API-ADM-13 응답. 접수했다는 뜻이고 돈이 돌아갔다는 뜻이 아니다. */
public record ReturnRetryResponse(Status status) {

    public enum Status {
        ACCEPTED
    }
}
