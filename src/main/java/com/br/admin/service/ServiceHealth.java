package com.br.admin.service;

import com.br.admin.client.ServiceHealthClient;
import com.br.admin.dto.ServiceHealthResponse;
import com.br.admin.entity.ServiceStatus;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 서비스 한 곳의 최근 상태. 확인 결과를 받는 스레드와 조회하는 스레드가 달라 메서드를 잠근다. */
@Slf4j
@RequiredArgsConstructor
class ServiceHealth {

    private static final long SLOW_MS = 1_000;
    private static final int CHANGE_AFTER = 2;
    private static final Duration STALE_AFTER = Duration.ofSeconds(90);

    private final String name;

    private ServiceStatus status = ServiceStatus.UNKNOWN;
    /** 지금 상태가 된 시각. 상태가 정해진 적이 없으면 null */
    private Instant since;
    private Instant checkedAt;
    private Long responseMs;
    /** 마지막 확인에서 본 것과, 그것이 연속으로 나온 횟수 */
    private ServiceStatus seen;
    private int seenCount;

    synchronized void record(ServiceHealthClient.Result result, Instant now) {
        if (isStale(now)) {
            since = unknownSince();
            status = ServiceStatus.UNKNOWN;
            seenCount = 0;
        }
        ServiceStatus latest = statusOf(result);
        seenCount = latest == seen ? seenCount + 1 : 1;
        seen = latest;
        checkedAt = now;
        responseMs = result.responseMs();

        // 상태는 2번 연속일 때만 바꾼다. 확인 전에서 정상으로 가는 것만 한 번으로 된다
        boolean firstUp = status == ServiceStatus.UNKNOWN && latest == ServiceStatus.UP;
        if (latest != status && (firstUp || seenCount >= CHANGE_AFTER)) {
            log.info("서비스 상태가 바뀜: service={} {} -> {}, 실패 까닭={}", name, status, latest, result.failure());
            status = latest;
            since = now;
        }
    }

    synchronized ServiceHealthResponse view(Instant now) {
        if (isStale(now)) {
            return new ServiceHealthResponse(name, ServiceStatus.UNKNOWN, null, checkedAt, unknownSince());
        }
        return new ServiceHealthResponse(name, status, responseMs, checkedAt, since);
    }

    /** 마지막 확인이 오래됐을 때 확인 전이 된 시각. 이미 확인 전이었으면 그 시각을 잇는다. */
    private Instant unknownSince() {
        return status == ServiceStatus.UNKNOWN ? since : checkedAt.plus(STALE_AFTER);
    }

    private boolean isStale(Instant now) {
        return checkedAt != null && Duration.between(checkedAt, now).compareTo(STALE_AFTER) > 0;
    }

    private static ServiceStatus statusOf(ServiceHealthClient.Result result) {
        if (!result.ok()) {
            return ServiceStatus.DOWN;
        }
        return result.responseMs() < SLOW_MS ? ServiceStatus.UP : ServiceStatus.SLOW;
    }
}
