package com.br.admin.controller;

import com.br.admin.dto.AdminLoginRequest;
import com.br.admin.dto.AdminLoginResponse;
import com.br.admin.dto.AdminTokenRefreshRequest;
import com.br.admin.dto.AdminTokenRefreshResponse;
import com.br.admin.service.AdminAuthService;
import com.br.common.auth.AuthUser;
import com.br.common.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 관리자 로그인, 토큰 재발급, 로그아웃 */
@RestController
@RequestMapping("/api/v1/admin/auth")
@RequiredArgsConstructor
public class AdminAuthController {

    private final AdminAuthService adminAuthService;

    @Operation(summary = "API-ADM-01 / F-ADM-01 관리자 로그인")
    @PostMapping("/login")
    public AdminLoginResponse login(@Valid @RequestBody AdminLoginRequest request) {
        return adminAuthService.login(request);
    }

    @Operation(summary = "API-ADM-09 / F-ADM-01 관리자 토큰 재발급")
    @PostMapping("/token/refresh")
    public AdminTokenRefreshResponse refresh(@Valid @RequestBody AdminTokenRefreshRequest request) {
        return adminAuthService.refresh(request);
    }

    @Operation(summary = "API-ADM-10 / F-ADM-01 관리자 로그아웃")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@CurrentUser AuthUser operator) {
        adminAuthService.logout(operator.sessionId());
    }
}
