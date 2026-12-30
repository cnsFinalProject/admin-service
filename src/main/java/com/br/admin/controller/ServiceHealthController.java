package com.br.admin.controller;

import com.br.admin.dto.ServicesHealthResponse;
import com.br.admin.service.ServiceHealthService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 서비스 상태 조회. 세 역할 모두 볼 수 있고 활동 기록을 남기지 않는다. */
@RestController
@RequestMapping("/api/v1/admin/services")
@RequiredArgsConstructor
public class ServiceHealthController {

    private final ServiceHealthService serviceHealthService;

    @Operation(summary = "API-ADM-08 / F-ADM-08 서비스 상태 조회")
    @GetMapping("/health")
    public ResponseEntity<ServicesHealthResponse> health() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(serviceHealthService.get());
    }
}
