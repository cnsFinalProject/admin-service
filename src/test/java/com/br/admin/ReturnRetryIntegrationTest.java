package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.br.admin.repository.OperatorSessionRepository;
import com.br.admin.service.AuditEntry;
import com.br.admin.service.AuditLogService;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** 실제 MariaDB와 Valkey에, trade-service 자리에는 INT-TR-08처럼 답하는 HTTP 서버를 둔다. */
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "SERVICE_TOKEN=it-service-token")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("재반환 요청(API-ADM-13)")
class ReturnRetryIntegrationTest {

    private static final String SESSION_ID = "it-session";
    private static final String REASON = "주계좌를 바꿨다고 함";

    private static StubService trade;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper jsonMapper;
    @Autowired
    private OperatorSessionRepository sessions;
    @Autowired
    private AuditLogService auditLogService;
    @Autowired
    private HikariDataSource pool;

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
        trade.answer(202, "");
    }

    @Test
    void ADMIN이_누르면_요청을_먼저_기록하고_trade를_한_번_부른_뒤_접수를_새_줄로_남긴다() throws Exception {
        long operatorId = login("ADMIN");
        List<List<String>> recordedBeforeAnswer = new ArrayList<>();
        trade.answer(exchange -> {
            recordedBeforeAnswer.add(logs());
            StubService.reply(exchange, 202, "");
        });

        MockHttpServletResponse response = retry(operatorId, "  " + REASON + " ");

        assertThat(response.getStatus()).isEqualTo(202);
        assertThat(JsonPath.<Map<String, Object>>read(body(response), "$")).isEqualTo(Map.of("status", "ACCEPTED"));
        assertThat(trade.calls).containsExactly(
            "POST /internal/transfers/51/return-retry {\"operatorId\":" + operatorId + "} it-service-token it-trace");
        String requested = operatorId + "|RETURN_RETRY_REQUESTED|51|" + REASON + "|null|it-trace";
        assertThat(recordedBeforeAnswer).containsExactly(List.of(requested));
        assertThat(logs()).containsExactly(requested, operatorId + "|RETURN_RETRY_ACCEPTED|51|null|null|it-trace");
    }

    /** trade는 두 헤더로 반환 단계의 등록자를 운영자로 적고, 재반환을 누른 때부터 30분을 센다. common이 받은 헤더를 넘긴다. */
    @Test
    void 누른_운영자의_번호와_ADMIN_역할이_trade까지_간다() throws Exception {
        long operatorId = login("ADMIN");
        List<String> received = new CopyOnWriteArrayList<>();
        trade.answer(exchange -> {
            received.add(exchange.getRequestHeaders().get("X-User-Id") + " " + exchange.getRequestHeaders().get("X-User-Role"));
            StubService.reply(exchange, 202, "");
        });

        assertThat(retry(operatorId, REASON).getStatus()).isEqualTo(202);

        assertThat(received).containsExactly("[" + operatorId + "] [ADMIN]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"RISK_MANAGER", "VIEWER"})
    void ADMIN이_아닌_역할은_403이고_trade를_부르지_않는다(String role) throws Exception {
        long operatorId = login(role);

        assertCode(retry(operatorId, REASON), 403, "FORBIDDEN");
        assertThat(trade.calls).isEmpty();
        assertThat(logs()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "409, 409, INVALID_STATE, -, RETURN_RETRY_FAILED, INVALID_STATE",
        "503, 503, UPSTREAM_UNAVAILABLE, NOT_ACCEPTED, RETURN_RETRY_FAILED, TRADE_503",
        "500, 503, UPSTREAM_UNAVAILABLE, UNKNOWN, RETURN_RETRY_UNKNOWN, TRADE_500",
        // 명세에 없는 답(서비스 토큰이 틀림). 접수되지 않았다고 단정하지 않는다
        "401, 503, UPSTREAM_UNAVAILABLE, UNKNOWN, RETURN_RETRY_UNKNOWN, TRADE_500"
    })
    void trade가_접수하지_않으면_원인을_새_줄로_남기고_접수되지_않음과_모름을_나눠_답한다(
        int tradeStatus, int status, String code, String result, String action, String cause
    ) throws Exception {
        long operatorId = login("ADMIN");
        trade.answer(tradeStatus, "{\"code\": \"ANY\", \"details\": {\"status\": \"UNKNOWN\"}}");

        assertResult(retry(operatorId, REASON), status, code, result);
        assertThat(trade.calls).hasSize(1);
        assertRecorded(operatorId, action, cause);
    }

    @Test
    void trade가_시간_안에_답하지_않으면_모름이고_다시_부르지_않는다() throws Exception {
        long operatorId = login("ADMIN");
        trade.answer(exchange -> {
            StubService.sleep(4000);
            exchange.close();
        });

        long startedAt = System.nanoTime();
        assertResult(retry(operatorId, REASON), 503, "UPSTREAM_UNAVAILABLE", "UNKNOWN");

        assertThat(tookSince(startedAt)).isLessThan(Duration.ofMillis(3500));
        assertThat(trade.calls).hasSize(1);
        assertRecorded(operatorId, "RETURN_RETRY_UNKNOWN", "TIMEOUT");
    }

    /** 상태 코드를 받았어도 답이 끝나지 않았으면 접수됐는지 모르는 것으로 본다. Feign은 길이를 알고 8KB 이하인 본문만 미리 읽는다. */
    @ParameterizedTest(name = "{0}, 본문 길이 {1}(0은 길이를 알리지 않음)")
    @CsvSource({"202, 100", "503, 100", "202, 16384", "503, 16384", "202, 0", "409, 0", "503, 0"})
    void trade가_상태_줄만_보내고_본문에서_멈춰도_모름이고_결과_줄을_남긴다(int tradeStatus, long length) throws Exception {
        long operatorId = login("ADMIN");
        trade.answer(exchange -> {
            exchange.sendResponseHeaders(tradeStatus, length);
            exchange.getResponseBody().flush();
            StubService.sleep(4000);
            exchange.close();
        });

        long startedAt = System.nanoTime();
        assertResult(retry(operatorId, REASON), 503, "UPSTREAM_UNAVAILABLE", "UNKNOWN");
        assertThat(tookSince(startedAt)).isLessThan(Duration.ofMillis(3500));
        assertThat(trade.calls).hasSize(1);
        assertRecorded(operatorId, "RETURN_RETRY_UNKNOWN", "TIMEOUT");
    }

    @Test
    void trade가_길이를_알리지_않은_본문을_조금씩_나눠_보내면_끝까지_기다리지_않고_모름이다() throws Exception {
        long operatorId = login("ADMIN");
        trade.answer(exchange -> {
            exchange.sendResponseHeaders(202, 0);
            for (int i = 0; i < 30; i++) {
                exchange.getResponseBody().write(' ');
                exchange.getResponseBody().flush();
                StubService.sleep(200);
            }
            exchange.close();
        });

        long startedAt = System.nanoTime();
        assertResult(retry(operatorId, REASON), 503, "UPSTREAM_UNAVAILABLE", "UNKNOWN");
        assertThat(tookSince(startedAt)).isLessThan(Duration.ofSeconds(4));
        assertThat(trade.calls).hasSize(1);
        assertRecorded(operatorId, "RETURN_RETRY_UNKNOWN", "TIMEOUT");
    }

    /** 스프링은 JSON 본문의 길이를 알리지 않고 보낼 때가 많다. */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "202, 202, RETURN_RETRY_ACCEPTED, -",
        "409, 409, RETURN_RETRY_FAILED, INVALID_STATE",
        "503, 503, RETURN_RETRY_FAILED, TRADE_503"
    })
    void 길이를_알리지_않은_본문도_끝까지_오면_상태_코드대로_답한다(int tradeStatus, int status, String action, String cause) throws Exception {
        long operatorId = login("ADMIN");
        trade.answer(exchange -> {
            exchange.sendResponseHeaders(tradeStatus, 0);
            exchange.getResponseBody().write("{\"code\": \"ANY\"}".getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });

        assertThat(retry(operatorId, REASON).getStatus()).isEqualTo(status);
        assertRecorded(operatorId, action, String.valueOf(cause));
    }

    /** JDK의 HTTP 클라이언트는 다시 쓰던 연결이 끊기면 POST도 스스로 다시 보낼 수 있다. */
    @Test
    void 다시_쓰던_연결이_답_없이_끊겨도_trade를_두_번_부르지_않는다() throws Exception {
        long operatorId = login("ADMIN");
        for (int i = 0; i < 3; i++) {
            trade.answer(202, "{}");
            assertThat(retry(operatorId, REASON).getStatus()).isEqualTo(202);
            jdbc.update("DELETE FROM tb_adt_log_l");
            trade.calls.clear();
            trade.answer(HttpExchange::close);

            assertResult(retry(operatorId, REASON), 503, "UPSTREAM_UNAVAILABLE", "UNKNOWN");
            assertThat(trade.calls).hasSize(1);
            assertRecorded(operatorId, "RETURN_RETRY_UNKNOWN", "TIMEOUT");
            jdbc.update("DELETE FROM tb_adt_log_l");
        }
    }

    @Test
    void trade에_연결하지_못하면_접수되지_않음이다() throws Exception {
        long operatorId = login("ADMIN");

        trade.whileDown(() -> assertResult(retry(operatorId, REASON), 503, "UPSTREAM_UNAVAILABLE", "NOT_ACCEPTED"));

        assertRecorded(operatorId, "RETURN_RETRY_FAILED", "CONNECT_FAILED");
    }

    @Test
    void 이유가_없거나_길거나_송금_번호가_숫자가_아니면_400이고_아무것도_하지_않는다() throws Exception {
        long operatorId = login("ADMIN");

        for (String reason : new String[] {null, "", "  \t\n", "　", "가".repeat(201)}) {
            MockHttpServletResponse response = retry(operatorId, reason);
            assertCode(response, 400, "VALIDATION_FAILED");
            assertThat(JsonPath.<String>read(body(response), "$.fieldErrors[0].field")).isEqualTo("reason");
        }
        assertCode(retry(operatorId, "abc", REASON), 400, "VALIDATION_FAILED");
        assertThat(trade.calls).isEmpty();
        assertThat(logs()).isEmpty();

        assertThat(retry(operatorId, "가".repeat(200)).getStatus()).isEqualTo(202);
    }

    @Test
    void 요청을_기록하지_못하면_trade를_부르지_않고_이유를_로그에_남기지_않는다(CapturedOutput output) throws Exception {
        long operatorId = login("ADMIN");
        withoutSaving("RETURN_RETRY_REQUESTED", () ->
            assertCode(retry(operatorId, "leakprobe"), 503, "AUDIT_LOG_FAILED"));

        assertThat(trade.calls).isEmpty();
        assertThat(logs()).isEmpty();
        assertThat(output).contains("활동 기록을 저장하지 못함").doesNotContain("leakprobe");
    }

    @Test
    void 결과_줄을_남기지_못해도_trade의_답을_그대로_주고_서버_로그에_남긴다(CapturedOutput output) throws Exception {
        long operatorId = login("ADMIN");
        withoutSaving("RETURN_RETRY_ACCEPTED", () -> assertThat(retry(operatorId, REASON).getStatus()).isEqualTo(202));
        assertThat(output).contains("재반환 결과를 활동 기록에 남기지 못함: action=RETURN_RETRY_ACCEPTED, transferId=51, operatorId=" + operatorId);

        trade.answer(500, "{}");
        withoutSaving("RETURN_RETRY_UNKNOWN", () ->
            assertResult(retry(operatorId, REASON), 503, "UPSTREAM_UNAVAILABLE", "UNKNOWN"));
        assertThat(output).contains("action=RETURN_RETRY_UNKNOWN", "cause=TRADE_500");

        assertThat(logs()).hasSize(2).allMatch(row -> row.contains("RETURN_RETRY_REQUESTED"));
    }

    @Test
    void DB_연결을_늦게_얻으면_기록도_실행도_하지_않는다() throws Exception {
        long operatorId = login("ADMIN");
        List<Connection> held = holdAllConnections();
        // 로그인 확인이 2초를 쓴다
        CompletableFuture<Void> released = later(2000, () -> closeAll(held));

        long startedAt = System.nanoTime();
        assertCode(retry(operatorId, REASON), 503, "AUDIT_LOG_FAILED");

        assertThat(tookSince(startedAt)).isLessThan(Duration.ofSeconds(5));
        released.get(10, TimeUnit.SECONDS);
        assertThat(trade.calls).isEmpty();
        assertThat(logs()).isEmpty();
    }

    @Test
    void 정한_때가_지나도록_DB_연결을_얻지_못하면_뒤늦게_저장하지_않는다() throws Exception {
        long operatorId = login("ADMIN");
        List<Connection> held = holdAllConnections();
        CompletableFuture<Void> released = later(1500, () -> closeAll(held));

        assertThat(CompletableFuture.supplyAsync(() -> auditLogService.recordBefore(
            AuditEntry.returnRetryRequested(operatorId, 51L, REASON), System.nanoTime() + 1_000_000_000L)))
            .failsWithin(Duration.ofSeconds(5)).withThrowableThat().havingCause().withMessageContaining("활동 기록");

        released.get(10, TimeUnit.SECONDS);
        assertThat(logs()).isEmpty();
    }

    @Test
    void 정한_때_전에_DB_연결을_얻으면_1초_넘게_기다렸어도_저장한다() throws Exception {
        long operatorId = login("ADMIN");
        List<Connection> held = holdAllConnections();
        CompletableFuture<Void> released = later(1500, () -> closeAll(held));

        auditLogService.recordBefore(
            AuditEntry.returnRetryRequested(operatorId, 51L, REASON), System.nanoTime() + 2_500_000_000L);

        released.get(10, TimeUnit.SECONDS);
        assertThat(logs()).hasSize(1);
    }

    /** 로그인 확인의 연결 대기 → 요청 기록의 잠금 → trade 지연 → 앞 기록 대기 → 결과 기록의 연결 대기 */
    @Test
    void 기다리는_일이_모두_겹쳐도_gateway의_10초_안에_trade의_답을_준다(CapturedOutput output) throws Exception {
        long operatorId = login("ADMIN");
        List<Connection> held = holdAllConnections();
        Connection forLogin = held.removeFirst();
        Connection locking = held.getFirst();
        locking.setAutoCommit(false);
        locking.createStatement().executeQuery("SELECT sn FROM tb_adt_log_l FOR UPDATE");
        CompletableFuture<Void> loginReleased = later(800, forLogin::close);
        CompletableFuture<Void> unlocked = later(1300, locking::rollback);
        List<CompletableFuture<Void>> otherRecord = new ArrayList<>();
        trade.answer(exchange -> {
            try {
                held.add(pool.getConnection());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            // 다른 기록이 앞에서 DB 연결을 3초 기다린다
            otherRecord.add(CompletableFuture.runAsync(() -> auditLogService.record(AuditEntry.memberSearch(operatorId, true))));
            StubService.sleep(1800);
            StubService.reply(exchange, 202, "");
        });

        long startedAt = System.nanoTime();
        MockHttpServletResponse response;
        Duration took;
        try {
            response = retry(operatorId, REASON);
            took = tookSince(startedAt);
        } finally {
            loginReleased.get(10, TimeUnit.SECONDS);
            unlocked.get(10, TimeUnit.SECONDS);
            closeAll(held);
        }

        assertThat(response.getStatus()).isEqualTo(202);
        assertThat(took).isBetween(Duration.ofSeconds(6), Duration.ofMillis(9500));
        assertThat(otherRecord.getFirst()).isCompletedExceptionally();
        assertThat(trade.calls).hasSize(1);
        assertThat(logs()).hasSize(1).allMatch(row -> row.contains("RETURN_RETRY_REQUESTED"));
        assertThat(output).contains("재반환 결과를 활동 기록에 남기지 못함: action=RETURN_RETRY_ACCEPTED");
    }

    private List<Connection> holdAllConnections() throws Exception {
        List<Connection> held = new ArrayList<>();
        while (held.size() < pool.getMaximumPoolSize()) {
            held.add(pool.getConnection());
        }
        return held;
    }

    private static void closeAll(List<Connection> held) throws Exception {
        for (Connection connection : held) {
            connection.close();
        }
    }

    private static CompletableFuture<Void> later(long millis, StubService.ThrowingRunnable work) {
        return CompletableFuture.runAsync(() -> {
            StubService.sleep(millis);
            try {
                work.run();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** 이 행위의 기록만 DB가 거절하게 한다. */
    private void withoutSaving(String action, StubService.ThrowingRunnable work) throws Exception {
        jdbc.execute("ALTER TABLE tb_adt_log_l ADD CONSTRAINT it_no_insert CHECK (act_cd <> '" + action + "')");
        try {
            work.run();
        } finally {
            jdbc.execute("ALTER TABLE tb_adt_log_l DROP CONSTRAINT it_no_insert");
        }
    }

    private long login(String role) {
        jdbc.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES ('it-retry', 'not-a-hash', '시험운영자', ?, 'ACTIVE', CURRENT_TIMESTAMP(3))
            """, role);
        long operatorId = jdbc.queryForObject("SELECT sn FROM tb_optr_m", Long.class);
        sessions.save(SESSION_ID, operatorId, "not-a-hash", Instant.now().plusSeconds(600));
        return operatorId;
    }

    private MockHttpServletResponse retry(long operatorId, String reason) throws Exception {
        return retry(operatorId, "51", reason);
    }

    private MockHttpServletResponse retry(long operatorId, String transferId, String reason) throws Exception {
        String json = reason == null ? "{}" : jsonMapper.writeValueAsString(Map.of("reason", reason));
        return mvc.perform(post("/api/v1/admin/transfers/" + transferId + "/return-retry")
            .contentType(MediaType.APPLICATION_JSON).content(json)
            .header("X-User-Id", operatorId)
            .header("X-User-Role", "ADMIN")
            .header("X-Session-Id", SESSION_ID)
            .header("X-Trace-Id", "it-trace")).andReturn().getResponse();
    }

    private void assertRecorded(long operatorId, String action, String cause) {
        assertThat(logs()).containsExactly(
            operatorId + "|RETURN_RETRY_REQUESTED|51|" + REASON + "|null|it-trace",
            operatorId + "|" + action + "|51|null|" + cause + "|it-trace");
    }

    private List<String> logs() {
        return jdbc.queryForList("""
            SELECT CONCAT_WS('|', optr_sn, act_cd, trgt_id, IFNULL(rsn_cn, 'null'),
                IFNULL(JSON_VALUE(dtl_cn, '$.cause'), 'null'), JSON_VALUE(dtl_cn, '$.traceId'))
            FROM tb_adt_log_l ORDER BY sn
            """, String.class);
    }

    private static Duration tookSince(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt);
    }

    private static void assertResult(MockHttpServletResponse response, int status, String code, String result) throws Exception {
        assertCode(response, status, code);
        assertThat(JsonPath.<Map<String, Object>>read(body(response), "$.details"))
            .isEqualTo(result == null ? Map.of() : Map.of("result", result));
    }

    private static void assertCode(MockHttpServletResponse response, int status, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(JsonPath.<String>read(body(response), "$.code")).isEqualTo(code);
    }

    private static String body(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString(StandardCharsets.UTF_8);
    }
}
