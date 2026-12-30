package com.br.admin.controller;

import com.br.admin.config.AdminAuthInterceptor;
import com.br.admin.config.AllowedRoles;
import com.br.admin.dto.ReturnRetryRequest;
import com.br.admin.dto.ReturnRetryResponse;
import com.br.admin.entity.OperatorRole;
import com.br.admin.service.ReturnRetryService;
import com.br.common.auth.AuthUser;
import com.br.common.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 반환 보류 송금의 재반환. ADMIN만 쓴다. */
@RestController
@RequiredArgsConstructor
public class ReturnRetryController {

    private final ReturnRetryService returnRetryService;

    @Operation(summary = "API-ADM-13 / F-ADM-06, F-ADM-07, F-TR-22 재반환 요청")
    @PostMapping("/api/v1/admin/transfers/{transferId}/return-retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @AllowedRoles(OperatorRole.ADMIN)
    public ReturnRetryResponse retry(
        @CurrentUser AuthUser operator,
        @PathVariable long transferId,
        @Valid @RequestBody ReturnRetryRequest request,
        @RequestAttribute(AdminAuthInterceptor.RECEIVED_AT) long receivedAt
    ) {
        return returnRetryService.retry(operator.userId(), transferId, request.reason(), receivedAt);
    }
}
