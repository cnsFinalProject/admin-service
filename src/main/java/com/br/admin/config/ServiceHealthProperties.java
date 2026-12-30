package com.br.admin.config;

import java.net.URI;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 서비스 상태 확인 설정(F-ADM-08).
 *
 * @param urls       서비스 이름과 상태 주소. 응답도 이 순서로 준다
 * @param grafanaUrl 관리자 웹이 링크로 열 Grafana 주소. 비어 있으면 설정이 없는 것이다
 */
@ConfigurationProperties("br.service-health")
public record ServiceHealthProperties(Map<String, URI> urls, @DefaultValue("") String grafanaUrl) {

    /** 주소가 비어 있거나 http, https가 아니거나 포트가 범위를 넘으면 「응답 없음」으로 보이지 않고 켜질 때 드러나게 한다. */
    public ServiceHealthProperties {
        urls.forEach((name, url) -> {
            boolean http = "http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme());
            if (!http || url.getHost() == null || url.getPort() > 65_535) {
                throw new IllegalArgumentException("상태 주소가 맞지 않습니다: br.service-health.urls." + name);
            }
        });
    }
}
