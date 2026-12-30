package com.br.admin.controller;

import com.br.admin.dto.IssueListResponse;
import com.br.admin.dto.IssueType;
import com.br.admin.service.IssueService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 처리 이상 건 조회. 세 역할 모두 쓰고, 본 기록은 남기지 않는다(F-ADM-07, 2차). */
@RestController
@RequiredArgsConstructor
public class IssueController {

    private final IssueService issueService;

    @Operation(summary = "API-ADM-06 / F-ADM-06, F-TR-23 처리 이상 건 조회")
    @GetMapping("/api/v1/admin/issues")
    public IssueListResponse getIssues(@RequestParam(required = false) IssueType type) {
        return issueService.getIssues(type);
    }
}
