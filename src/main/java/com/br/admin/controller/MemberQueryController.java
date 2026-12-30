package com.br.admin.controller;

import com.br.admin.dto.MemberDetailResponse;
import com.br.admin.dto.MemberListResponse;
import com.br.admin.service.MemberQueryService;
import com.br.common.auth.AuthUser;
import com.br.common.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 회원 조회. 세 역할 모두 쓴다. */
@RestController
@RequestMapping("/api/v1/admin/members")
@RequiredArgsConstructor
public class MemberQueryController {

    private final MemberQueryService memberQueryService;

    @Operation(summary = "API-ADM-03 / F-ADM-03, F-ADM-07 회원 조회")
    @GetMapping
    public MemberListResponse search(
        @CurrentUser AuthUser operator,
        @RequestParam @NotBlank(message = "아이디나 회원번호를 입력해 주세요.") String q
    ) {
        return memberQueryService.search(operator.userId(), q);
    }

    @Operation(summary = "API-ADM-11 / F-ADM-03, F-ADM-07 회원 상세 조회")
    @GetMapping("/{userId}")
    public MemberDetailResponse get(@CurrentUser AuthUser operator, @PathVariable @Positive long userId) {
        return memberQueryService.get(operator.userId(), userId);
    }
}
