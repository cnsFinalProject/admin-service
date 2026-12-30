package com.br.admin.service;

import com.br.admin.client.ServiceHealthClient;
import com.br.admin.config.ServiceHealthProperties;
import com.br.admin.dto.ServicesHealthResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 서비스 8곳의 지금 상태(F-ADM-08). 최근 결과만 메모리에 두고, 파드마다 따로 확인한다.
 * 조회는 모아 둔 값만 주므로 다른 서비스를 기다리지 않는다.
 */
@Service
public class ServiceHealthService {

    private final ServiceHealthClient client;
    private final ServiceHealthProperties properties;
    private final Clock clock;
    private final Map<String, ServiceHealth> services = new LinkedHashMap<>();

    public ServiceHealthService(ServiceHealthClient client, ServiceHealthProperties properties, Clock clock) {
        this.client = client;
        this.properties = properties;
        this.clock = clock;
        properties.urls().keySet().forEach(name -> services.put(name, new ServiceHealth(name)));
    }

    /** 답을 기다리지 않고 바로 끝난다. 답은 2초 안에 정해지므로 다음 확인과 겹치지 않는다. */
    @Scheduled(fixedRate = 30, timeUnit = TimeUnit.SECONDS)
    public void checkAll() {
        services.forEach((name, health) -> client.check(properties.urls().get(name))
            .thenAccept(result -> health.record(result, now())));
    }

    /** API-ADM-08 */
    public ServicesHealthResponse get() {
        Instant now = now();
        return new ServicesHealthResponse(
            services.values().stream().map(health -> health.view(now)).toList(), now, grafana());
    }

    /** TODO(결정필요): 끼워 넣을 주소와 전용 토큰은 Grafana가 준비된 뒤(WBS 2.5.8) 만든다. 그때까지 링크만 준다. */
    private ServicesHealthResponse.Grafana grafana() {
        String linkUrl = properties.grafanaUrl();
        return linkUrl.isBlank() ? null : new ServicesHealthResponse.Grafana(null, null, linkUrl);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
