package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.br.admin.repository.OperatorSessionRepository;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 실제 MariaDB와 Valkey에, trade-service 자리에는 INT-TR-06처럼 답하는 HTTP 서버를 둔다. */
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "SERVICE_TOKEN=it-service-token")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("처리 이상 건 조회(API-ADM-06)")
class IssueIntegrationTest {

    private static final String SESSION_ID = "it-session";
    private static final String HELD = """
        {"type": "RETURN_HELD", "transferId": 51, "requestNo": "T-20261229-0051", "kind": "DISBURSE",
         "since": "2026-12-29T01:00:00Z", "elapsedSeconds": 7200, "reason": "반환이 거절됨", "senderName": "rawprobe"}
        """;
    private static final String DELAYED = """
        {"type": "DELAYED", "transferId": 52, "requestNo": "R-20261229-0052", "kind": "REPAY",
         "since": "2026-12-29T02:00:00Z", "elapsedSeconds": 3600, "reason": "30분 넘게 확인 중"}
        """;

    private static StubService trade;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OperatorSessionRepository sessions;

    @DynamicPropertySource
    static void tradeAddress(DynamicPropertyRegistry registry) {
        registry.add("TRADE_URL", () -> trade.url());
        // 30초마다 도는 상태 확인이 가짜 서비스가 받은 호출에 섞이지 않게 다른 곳을 부르게 한다
        registry.add("br.service-health.urls.trade", () -> "http://localhost:1/actuator/health");
    }

    @BeforeAll
    static void trade를_띄운다() {
        trade = new StubService();
    }

    @AfterAll
    static void trade를_끈다() {
        trade.close();
    }

    @BeforeEach
    void 운영자와_기록을_비운다() {
        jdbc.update("DELETE FROM tb_adt_log_l");
        jdbc.update("DELETE FROM tb_optr_m");
        trade.calls.clear();
        trade.answer(200, "{\"items\": [" + HELD + "," + DELAYED + "]}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "RISK_MANAGER", "VIEWER"})
    void 세_역할_모두_명세의_칸만_받고_문서는_조회_불가이며_기록하지_않는다(String role) throws Exception {
        long operatorId = login(role);
        Instant before = Instant.now();

        MockHttpServletResponse response = call(operatorId, get("/api/v1/admin/issues"));

        assertThat(response.getStatus()).isEqualTo(200);
        Map<String, Object> json = JsonPath.read(body(response), "$");
        assertThat(json).containsOnlyKeys("items", "totalCount", "unavailable", "asOf")
            .containsEntry("totalCount", 2).containsEntry("unavailable", List.of("document"));
        assertThat(Instant.parse((String) json.get("asOf"))).isBetween(before, Instant.now());
        List<Map<String, Object>> items = JsonPath.read(body(response), "$.items");
        assertThat(items.get(0)).containsOnlyKeys("issueId", "type", "issueKind", "targetId", "requestNo", "docNo", "contractId",
                "status", "reason", "since", "elapsedSeconds")
            .containsEntry("issueId", "TRANSFER-51").containsEntry("type", "TRANSFER").containsEntry("issueKind", "RETURN_HELD")
            .containsEntry("targetId", 51).containsEntry("requestNo", "T-20261229-0051")
            .containsEntry("docNo", null).containsEntry("contractId", null)
            .containsEntry("status", "RETURN_HELD").containsEntry("reason", "반환이 거절됨")
            .containsEntry("since", "2026-12-29T01:00:00Z").containsEntry("elapsedSeconds", 7200);
        assertThat(items.get(1)).containsEntry("issueId", "REPAYMENT-52").containsEntry("type", "REPAYMENT")
            .containsEntry("issueKind", "DELAYED").containsEntry("status", "CONFIRMING");
        assertThat(trade.calls).containsExactly("GET /internal/admin/transfers/issues  it-service-token it-trace");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tb_adt_log_l", Long.class)).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "TRANSFER, 1, 51, '', 1",
        "REPAYMENT, 1, 52, '', 1",
        "DOCUMENT, 0, , document, 0"
    })
    void 구분을_고르면_그_건만_주고_맡지_않은_서비스를_조회_불가로_적지_않는다(
        String type, int count, Integer targetId, String unavailable, int tradeCalls
    ) throws Exception {
        MockHttpServletResponse response = call(login("VIEWER"), get("/api/v1/admin/issues").param("type", type));

        assertThat(JsonPath.<Integer>read(body(response), "$.totalCount")).isEqualTo(count);
        assertThat(JsonPath.<List<Integer>>read(body(response), "$.items[*].targetId"))
            .isEqualTo(targetId == null ? List.of() : List.of(targetId));
        assertThat(String.join(",", JsonPath.<List<String>>read(body(response), "$.unavailable"))).isEqualTo(unavailable);
        assertThat(trade.calls).hasSize(tradeCalls);
    }

    @Test
    void 없는_구분은_400이다() throws Exception {
        long operatorId = login("VIEWER");

        for (String type : new String[] {"IDENTITY", "leakprobe"}) {
            MockHttpServletResponse response = call(operatorId, get("/api/v1/admin/issues").param("type", type));
            assertThat(response.getStatus()).isEqualTo(400);
            assertThat(JsonPath.<String>read(body(response), "$.code")).isEqualTo("VALIDATION_FAILED");
        }
        assertThat(trade.calls).isEmpty();
    }

    @Test
    void 이상_건이_없으면_trade는_0건이고_조회_불가가_아니다() throws Exception {
        trade.answer(200, "{\"items\": []}");

        assertUnavailable(call(login("VIEWER"), get("/api/v1/admin/issues")), "document");
    }

    @Test
    void 멈춘_시각이_없는_건도_빼지_않고_null로_준다() throws Exception {
        trade.answer(200, "{\"items\": [" + HELD.replace("\"2026-12-29T01:00:00Z\"", "null").replace("7200", "null") + "]}");

        Map<String, Object> item = JsonPath.read(body(call(login("VIEWER"), get("/api/v1/admin/issues"))), "$.items[0]");
        assertThat(item).containsEntry("since", null).containsEntry("elapsedSeconds", null).containsEntry("targetId", 51);
    }

    @Test
    void 은행_점검_대기도_trade가_주기_시작하면_그대로_보인다() throws Exception {
        trade.answer(200, "{\"items\": [" + DELAYED.replace("DELAYED", "BANK_MAINTENANCE_WAIT") + "]}");

        Map<String, Object> item = JsonPath.read(body(call(login("VIEWER"), get("/api/v1/admin/issues"))), "$.items[0]");
        assertThat(item).containsEntry("issueKind", "BANK_MAINTENANCE_WAIT").containsEntry("status", "CONFIRMING");
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "500; {}",
        "503; {}",
        "401; {\"code\": \"UNAUTHENTICATED\"}",
        "404; {\"code\": \"NOT_FOUND\"}",
        "204; ''",
        "200; {}",
        "200; {\"items\": \"leakprobe\"}",
        "200; {\"items\": [{\"type\": \"DELAYED\", \"kind\": \"REPAY\", \"requestNo\": \"leakprobe\"}]}",
        "200; {\"items\": [{\"type\": \"leakprobe\", \"transferId\": 1, \"kind\": \"REPAY\"}]}"
    })
    void trade가_제대로_답하지_않으면_0건이_아니라_조회_불가다(int status, String answer, CapturedOutput output) throws Exception {
        trade.answer(status, answer);

        assertUnavailable(call(login("ADMIN"), get("/api/v1/admin/issues")), "trade", "document");
        assertThat(output).contains("이상 건을 trade에서 받지 못함").doesNotContain("leakprobe");
    }

    @Test
    void trade가_늦거나_끊기거나_연결되지_않으면_조회_불가다() throws Exception {
        long operatorId = login("ADMIN");
        trade.answer(exchange -> {
            StubService.sleep(4000);
            exchange.close();
        });
        long startedAt = System.nanoTime();
        assertUnavailable(call(operatorId, get("/api/v1/admin/issues")), "trade", "document");
        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofMillis(3500));

        trade.answer(exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().flush();
            StubService.sleep(4000);
            exchange.close();
        });
        assertUnavailable(call(operatorId, get("/api/v1/admin/issues")), "trade", "document");

        trade.answer(HttpExchange::close);
        assertUnavailable(call(operatorId, get("/api/v1/admin/issues")), "trade", "document");

        trade.whileDown(() -> assertUnavailable(call(operatorId, get("/api/v1/admin/issues")), "trade", "document"));
    }

    private static void assertUnavailable(MockHttpServletResponse response, String... services) throws Exception {
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(JsonPath.<List<Object>>read(body(response), "$.items")).isEmpty();
        assertThat(JsonPath.<Integer>read(body(response), "$.totalCount")).isZero();
        assertThat(JsonPath.<List<String>>read(body(response), "$.unavailable")).containsExactly(services);
    }

    private long login(String role) {
        jdbc.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES ('it-issue', 'not-a-hash', '시험운영자', ?, 'ACTIVE', CURRENT_TIMESTAMP(3))
            """, role);
        long operatorId = jdbc.queryForObject("SELECT sn FROM tb_optr_m", Long.class);
        sessions.save(SESSION_ID, operatorId, "not-a-hash", Instant.now().plusSeconds(600));
        return operatorId;
    }

    private MockHttpServletResponse call(long operatorId, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request
            .header("X-User-Id", operatorId)
            .header("X-User-Role", "ADMIN")
            .header("X-Session-Id", SESSION_ID)
            .header("X-Trace-Id", "it-trace")).andReturn().getResponse();
    }

    private static String body(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString(StandardCharsets.UTF_8);
    }
}
