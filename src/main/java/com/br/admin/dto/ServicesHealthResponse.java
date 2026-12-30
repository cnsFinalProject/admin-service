package com.br.admin.dto;

import java.time.Instant;
import java.util.List;

/**
 * API-ADM-08 응답.
 *
 * @param asOf    응답을 만든 시각
 * @param grafana 설정이 없으면 null
 */
public record ServicesHealthResponse(List<ServiceHealthResponse> services, Instant asOf, Grafana grafana) {

    /** embedUrl과 expiresAt이 null이면 링크만 연다. */
    public record Grafana(String embedUrl, Instant expiresAt, String linkUrl) {
    }
}
