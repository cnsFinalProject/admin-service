package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.br.admin.repository.OperatorSessionRepository;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 실제 MariaDB와 Valkey로 권한과 활동 기록을 확인한다. */
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("서비스 상태 조회 API")
class ServiceHealthIntegrationTest {

    private static final String SESSION_ID = "it-health-session";
    private static HttpServer server;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OperatorSessionRepository sessions;

    /** user 자리에서 정상으로 답하는 서버. 나머지 주소는 연결되지 않는다 */
    @DynamicPropertySource
    static void urls(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        registry.add("USER_URL", () -> "http://localhost:" + server.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM tb_optr_m WHERE lgn_id = 'it-health'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "RISK_MANAGER", "VIEWER"})
    void 세_역할_모두_8곳을_보고_활동_기록은_남지_않는다(String role) throws Exception {
        long operatorId = login(role);
        long before = countLogs();

        MockHttpServletResponse response = call(operatorId, "ADMIN");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(response.getContentAsString(), "$.services[*].name")).containsExactly(
            "gateway", "user", "contract", "trade", "document", "notification", "ai", "admin");
        assertThat(countLogs()).isEqualTo(before);
    }

    @Test
    void 켜지면_저절로_확인을_시작한다() throws Exception {
        long operatorId = login("VIEWER");
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        // 첫 답이 느리면 확인 전일 수 있어 상태가 아니라 확인한 시각을 본다
        String checkedAt;
        do {
            Thread.sleep(200);
            checkedAt = JsonPath.<List<String>>read(
                call(operatorId, "ADMIN").getContentAsString(), "$.services[?(@.name == 'user')].checkedAt").getFirst();
        } while (checkedAt == null && System.nanoTime() < deadline);

        assertThat(checkedAt).isNotNull();
    }

    @Test
    void 로그인하지_않았으면_401이고_회원_토큰이면_403이다() throws Exception {
        assertThat(mvc.perform(get("/api/v1/admin/services/health")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(call(login("ADMIN"), "USER").getStatus()).isEqualTo(403);
    }

    private long login(String role) {
        jdbc.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES ('it-health', 'not-a-hash', '시험운영자', ?, 'ACTIVE', CURRENT_TIMESTAMP(3))
            """, role);
        long operatorId = jdbc.queryForObject("SELECT sn FROM tb_optr_m WHERE lgn_id = 'it-health'", Long.class);
        sessions.save(SESSION_ID, operatorId, "not-a-hash", Instant.now().plusSeconds(600));
        return operatorId;
    }

    private MockHttpServletResponse call(long operatorId, String userRole) throws Exception {
        return mvc.perform(get("/api/v1/admin/services/health")
            .header("X-User-Id", operatorId)
            .header("X-User-Role", userRole)
            .header("X-Session-Id", SESSION_ID)).andReturn().getResponse();
    }

    private long countLogs() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tb_adt_log_l", Long.class);
    }
}
