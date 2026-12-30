package com.br.admin.dto;

import com.br.admin.entity.ServiceStatus;
import java.time.Instant;

/**
 * 서비스 한 곳의 상태(API-ADM-08 services[]).
 *
 * @param responseMs 마지막 확인에서 답을 받은 시간(밀리초). 답이 없으면 null
 * @param checkedAt  마지막으로 확인한 시각. 확인한 적이 없으면 null
 * @param since      지금 상태가 된 시각. 켜진 뒤 상태가 한 번도 정해지지 않았으면 null
 */
public record ServiceHealthResponse(String name, ServiceStatus status, Long responseMs, Instant checkedAt, Instant since) {
}
