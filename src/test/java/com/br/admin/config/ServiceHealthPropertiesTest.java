package com.br.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.context.annotation.Configuration;

/** application.yaml을 그대로 읽어 확인한다. */
@DisplayName("상태 주소 설정")
class ServiceHealthPropertiesTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Config.class);

    @Test
    void 배포_기본값은_쿠버네티스_Service_주소_8곳이고_ai만_경로가_다르다() {
        context.run(it -> {
            ServiceHealthProperties properties = it.getBean(ServiceHealthProperties.class);
            assertThat(properties.urls().keySet()).containsExactly(
                "gateway", "user", "contract", "trade", "document", "notification", "ai", "admin");
            assertThat(properties.urls().get("trade")).hasToString("http://trade-service:8080/actuator/health");
            assertThat(properties.urls().get("ai")).hasToString("http://ai-service:8080/health");
            assertThat(properties.urls().get("admin")).hasToString("http://localhost:8080/actuator/health");
            assertThat(properties.grafanaUrl()).isEmpty();
        });
    }

    @Test
    void 로컬은_각_서비스의_로컬_포트다() {
        context.withPropertyValues("spring.profiles.active=local").run(urls(it -> {
            assertThat(it.urls().get("user")).hasToString("http://localhost:8089/actuator/health");
            assertThat(it.urls().get("ai")).hasToString("http://localhost:8087/health");
            assertThat(it.urls().get("admin")).hasToString("http://localhost:8085/actuator/health");
        }));
    }

    @ParameterizedTest
    @CsvSource({"user, USER_URL, http://localhost:8089", "trade, TRADE_URL, http://localhost:8083"})
    void 내부_API를_부르는_서비스는_상태_확인도_같은_주소를_쓴다(String name, String variable, String local) {
        String baseUrl = "br." + name + ".base-url";
        context.withPropertyValues("spring.profiles.active=local").run(it ->
            assertThat(it.getEnvironment().getProperty(baseUrl)).isEqualTo(local));
        context.withPropertyValues(variable + "=http://other:9000").run(it -> {
            assertThat(it.getEnvironment().getProperty(baseUrl)).isEqualTo("http://other:9000");
            assertThat(it.getBean(ServiceHealthProperties.class).urls().get(name))
                .hasToString("http://other:9000/actuator/health");
        });
    }

    @Test
    void https_주소도_받는다() {
        context.withPropertyValues("TRADE_URL=https://other").run(urls(it ->
            assertThat(it.urls().get("trade")).hasToString("https://other/actuator/health")));
    }

    @Test
    void 주소는_환경마다_바꿀_수_있다() {
        context.withPropertyValues("TRADE_URL=http://other:9000", "GRAFANA_URL=https://grafana.example.com").run(urls(it -> {
            assertThat(it.urls().get("trade")).hasToString("http://other:9000/actuator/health");
            assertThat(it.grafanaUrl()).isEqualTo("https://grafana.example.com");
        }));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "htp://trade-service:8080", "ftp://trade-service:8080", "trade-service:8080",
        "http://trade-service:65536"})
    void 주소가_비었거나_http가_아니거나_포트가_범위를_넘으면_켜지지_않고_어느_설정인지_알린다(String url) {
        context.withPropertyValues("TRADE_URL=" + url).run(it ->
            assertThat(it).getFailure().rootCause().hasMessageContaining("br.service-health.urls.trade"));
    }

    private static ContextConsumer<AssertableApplicationContext> urls(Consumer<ServiceHealthProperties> check) {
        return it -> check.accept(it.getBean(ServiceHealthProperties.class));
    }

    @Configuration
    @EnableConfigurationProperties(ServiceHealthProperties.class)
    static class Config {
    }
}
