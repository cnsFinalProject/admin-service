package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.admin.entity.AuditLog;
import com.br.admin.repository.AuditLogRepository;
import com.br.admin.repository.OperatorSessionRepository;
import com.jayway.jsonpath.JsonPath;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 개발 환경처럼 DB 연결을 4개만 두고 실제 서버에 조회와 재반환을 함께 보낸다. */
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "spring.datasource.hikari.maximum-pool-size=4")
@DisplayName("DB 연결이 4개일 때의 동시 요청")
class SmallPoolConcurrencyTest {

    private static final int AT_ONCE = 40;
    private static final int ROUNDS = 30;
    private static final String SESSION_ID = "it-session";
    private static final String MEMBER = """
        "userId": 31, "loginIdMasked": null, "nameMasked": null, "phoneMasked": null, "status": "ACTIVE",
        "identityVerified": true, "primaryAccountSet": true, "createdAt": "2026-12-28T00:15:00Z"
        """;

    private static StubService user;
    private static StubService trade;

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private HikariDataSource pool;
    @Autowired
    private OperatorSessionRepository sessions;
    @Autowired
    private AuditLogRepository auditLogs;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("USER_URL", () -> user.url());
        registry.add("TRADE_URL", () -> trade.url());
        // 30초마다 도는 상태 확인이 가짜 서비스가 받은 호출에 섞이지 않게 다른 곳을 부르게 한다
        registry.add("br.service-health.urls.user", () -> "http://localhost:1/actuator/health");
        registry.add("br.service-health.urls.trade", () -> "http://localhost:1/actuator/health");
    }

    @BeforeAll
    static void 다른_서비스를_띄운다() {
        user = new StubService();
        trade = new StubService();
    }

    @AfterAll
    static void 다른_서비스를_끈다() {
        user.close();
        trade.close();
    }

    @Test
    void 조회와_재반환이_몰려도_멈추지_않고_기록이_빠지거나_끊기지_않는다() throws Exception {
        assertThat(pool.getMaximumPoolSize()).isEqualTo(4);
        jdbc.update("DELETE FROM tb_adt_log_l");
        jdbc.update("DELETE FROM tb_optr_m");
        long operatorId = login();
        user.answer(exchange -> {
            StubService.sleep(50);
            StubService.reply(exchange, 200, exchange.getRequestURI().getQuery().startsWith("q=")
                ? "{\"items\": [{" + MEMBER + "}]}" : "{\"member\": {" + MEMBER + ", \"pinLocked\": false}}");
        });
        // 같은 송금은 처음 한 번만 접수한다(INT-TR-08)
        Set<String> accepted = ConcurrentHashMap.newKeySet();
        trade.answer(exchange -> {
            StubService.sleep(50);
            if (exchange.getRequestMethod().equals("GET")) {
                StubService.reply(exchange, 200, "{\"items\": []}");
            } else {
                boolean first = accepted.add(exchange.getRequestURI().getPath());
                StubService.reply(exchange, first ? 202 : 409, first ? "" : "{\"code\": \"INVALID_STATE\"}");
            }
        });

        // 서버가 막 켜져 느린 때를 피하려고 같은 묶음을 한 번 먼저 보낸다
        sendTogether(operatorId, 100);
        jdbc.update("DELETE FROM tb_adt_log_l");
        accepted.clear();
        trade.calls.clear();

        Map<String, Integer> answers = sendTogether(operatorId, 200);

        // 느린 환경에서는 재반환의 1.5초 제한에 걸릴 수 있다. 그때는 기록하지 못해 실행하지 않았다는 503이어야 한다
        assertThat(answers).containsEntry("issues 200", ROUNDS).containsKeys("members 200", "transfers 202")
            .hasEntrySatisfying("transfers 202", count -> assertThat(count).isEqualTo(accepted.size()));
        assertThat(answers.keySet()).isSubsetOf("issues 200", "members 200", "members 503 AUDIT_LOG_FAILED",
            "transfers 202", "transfers 409", "transfers 503 AUDIT_LOG_FAILED");
        // 준 답마다 기록이 있고, trade를 부른 것은 모두 먼저 기록돼 있다
        assertThat(countLogs("MEMBER_%")).isEqualTo(answers.get("members 200"));
        assertThat(countLogs("RETURN_RETRY_ACCEPTED")).isEqualTo(answers.get("transfers 202"));
        assertThat(countLogs("RETURN_RETRY_FAILED")).isEqualTo(answers.getOrDefault("transfers 409", 0));
        assertThat(countLogs("RETURN_RETRY_REQUESTED"))
            .isGreaterThanOrEqualTo((int) trade.calls.stream().filter(call -> call.startsWith("POST")).count());
        assertHashesLinked();
    }

    /** @return 「주소 첫 부분 상태 코드」마다 받은 수. 답이 오지 않는 요청이 있으면 실패한다 */
    private Map<String, Integer> sendTogether(long operatorId, int firstTransferId) throws Exception {
        Map<String, Integer> answers = new TreeMap<>();
        try (HttpClient client = HttpClient.newHttpClient();
             ExecutorService operators = Executors.newFixedThreadPool(AT_ONCE)) {
            List<Future<String>> sent = new ArrayList<>();
            for (int i = 0; i < ROUNDS; i++) {
                String retry = "transfers/" + (firstTransferId + i) + "/return-retry";
                sent.add(operators.submit(() -> send(client, operatorId, "GET", "members?q=dowon")));
                sent.add(operators.submit(() -> send(client, operatorId, "GET", "members/31")));
                sent.add(operators.submit(() -> send(client, operatorId, "GET", "issues")));
                sent.add(operators.submit(() -> send(client, operatorId, "POST", retry)));
                sent.add(operators.submit(() -> send(client, operatorId, "POST", retry)));
            }
            for (Future<String> answer : sent) {
                answers.merge(answer.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            }
        }
        return answers;
    }

    private int countLogs(String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tb_adt_log_l WHERE act_cd LIKE ?", Integer.class, action);
    }

    private void assertHashesLinked() {
        String previousHash = AuditLog.FIRST_PREVIOUS_HASH;
        for (long id : jdbc.queryForList("SELECT sn FROM tb_adt_log_l ORDER BY sn", Long.class)) {
            AuditLog log = auditLogs.findById(id).orElseThrow();
            assertThat(log.getPreviousHash()).isEqualTo(previousHash);
            assertThat(log.getHash()).isEqualTo(log.calculateHash());
            previousHash = log.getHash();
        }
    }

    private long login() {
        jdbc.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES ('it-pool', 'not-a-hash', '시험운영자', 'ADMIN', 'ACTIVE', CURRENT_TIMESTAMP(3))
            """);
        long operatorId = jdbc.queryForObject("SELECT sn FROM tb_optr_m", Long.class);
        sessions.save(SESSION_ID, operatorId, "not-a-hash", Instant.now().plusSeconds(600));
        return operatorId;
    }

    /** @return 「주소 첫 부분 상태 코드」. 503이면 오류 코드까지 */
    private String send(HttpClient client, long operatorId, String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/" + path))
            .method(method, method.equals("GET") ? BodyPublishers.noBody() : BodyPublishers.ofString("{\"reason\": \"test\"}"))
            .header("Content-Type", "application/json")
            .header("X-User-Id", String.valueOf(operatorId))
            .header("X-User-Role", "ADMIN")
            .header("X-Session-Id", SESSION_ID)
            .timeout(Duration.ofSeconds(30))
            .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        String code = response.statusCode() == 503 ? " " + JsonPath.<String>read(response.body(), "$.code") : "";
        return path.split("[/?]")[0] + " " + response.statusCode() + code;
    }
}
