package com.br.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.br.admin.client.ServiceHealthClient;
import com.br.admin.client.ServiceHealthClient.Result;
import com.br.admin.config.ServiceHealthProperties;
import com.br.admin.controller.ServiceHealthController;
import com.br.admin.dto.ServiceHealthResponse;
import com.br.admin.dto.ServicesHealthResponse;
import com.br.admin.entity.ServiceStatus;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@DisplayName("서비스 상태 모으기")
class ServiceHealthServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-04T00:00:00.123456Z");
    private static final Instant NOW_MS = Instant.parse("2027-01-04T00:00:00.123Z");
    private static final URI TRADE = URI.create("http://trade.test/actuator/health");
    private static final URI AI = URI.create("http://ai.test/health");

    private final ServiceHealthClient client = mock(ServiceHealthClient.class);

    @Test
    void 한_곳이_답하지_않아도_다른_곳과_다음_확인이_밀리지_않는다() {
        when(client.check(TRADE)).thenReturn(new CompletableFuture<>());
        when(client.check(AI)).thenReturn(CompletableFuture.completedFuture(new Result(true, 40L, null)));
        ServiceHealthService service = service("");

        service.checkAll();
        service.checkAll();

        verify(client, times(2)).check(TRADE);
        verify(client, times(2)).check(AI);
        assertThat(service.get().services()).containsExactly(
            new ServiceHealthResponse("trade", ServiceStatus.UNKNOWN, null, null, null),
            new ServiceHealthResponse("ai", ServiceStatus.UP, 40L, NOW_MS, NOW_MS));
    }

    @Test
    void 한_곳을_부르다_예외가_나도_뒤의_서비스를_확인하고_그_서비스는_응답_없음이다() {
        when(client.check(TRADE)).thenThrow(new IllegalArgumentException("invalid URI scheme"));
        when(client.check(AI)).thenReturn(CompletableFuture.completedFuture(new Result(true, 40L, null)));
        ServiceHealthService service = service("");

        service.checkAll();
        service.checkAll();

        assertThat(service.get().services()).extracting(ServiceHealthResponse::status)
            .containsExactly(ServiceStatus.DOWN, ServiceStatus.UP);
    }

    @Test
    void Grafana_설정이_없으면_null이고_주소만_있으면_링크만_준다() {
        assertThat(service("").get().grafana()).isNull();
        assertThat(service("https://grafana.example.com").get().grafana())
            .isEqualTo(new ServicesHealthResponse.Grafana(null, null, "https://grafana.example.com"));
    }

    @Test
    void 응답은_명세의_칸만_있고_저장하지_못하게_한다() throws Exception {
        MockHttpServletResponse response = MockMvcBuilders
            .standaloneSetup(new ServiceHealthController(service("https://grafana.example.com"))).build()
            .perform(get("/api/v1/admin/services/health")).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        Map<String, Object> body = JsonPath.read(response.getContentAsString(), "$");
        assertThat(body).containsOnlyKeys("services", "asOf", "grafana").containsEntry("asOf", "2027-01-04T00:00:00.123Z");
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.services[0]"))
            .containsOnlyKeys("name", "status", "responseMs", "checkedAt", "since")
            .containsEntry("name", "trade").containsEntry("status", "UNKNOWN").containsEntry("checkedAt", null);
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.grafana"))
            .containsOnlyKeys("embedUrl", "expiresAt", "linkUrl").containsEntry("embedUrl", null);
    }

    private ServiceHealthService service(String grafanaUrl) {
        Map<String, URI> urls = new LinkedHashMap<>();
        urls.put("trade", TRADE);
        urls.put("ai", AI);
        return new ServiceHealthService(
            client, new ServiceHealthProperties(urls, grafanaUrl), Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
