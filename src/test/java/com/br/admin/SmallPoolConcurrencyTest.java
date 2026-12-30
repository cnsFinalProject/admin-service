package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.admin.entity.AuditLog;
import com.br.admin.repository.AuditLogRepository;
import com.br.admin.repository.OperatorSessionRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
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

        Map<String, Integer> answers = new TreeMap<>();
        List<Long> millis = new ArrayList<>();
        try (HttpClient client = HttpClient.newHttpClient();
             ExecutorService operators = Executors.newFixedThreadPool(AT_ONCE)) {
            // 서버가 막 켜져 느린 첫 요청은 재지 않는다
            for (String path : List.of("members/31", "issues")) {
                send(client, operatorId, "GET", path, new ArrayList<>());
            }
            send(client, operatorId, "POST", "transfers/99/return-retry", new ArrayList<>());
            jdbc.update("DELETE FROM tb_adt_log_l");

            List<Future<String>> sent = new ArrayList<>();
            List<Long> took = Collections.synchronizedList(millis);
            for (int i = 0; i < ROUNDS; i++) {
                sent.add(operators.submit(() -> send(client, operatorId, "GET", "members?q=dowon", took)));
                sent.add(operators.submit(() -> send(client, operatorId, "GET", "members/31", took)));
                sent.add(operators.submit(() -> send(client, operatorId, "GET", "issues", took)));
                String retry = "transfers/" + (100 + i) + "/return-retry";
                sent.add(operators.submit(() -> send(client, operatorId, "POST", retry, took)));
                sent.add(operators.submit(() -> send(client, operatorId, "POST", retry, took)));
            }
            for (Future<String> answer : sent) {
                answers.merge(answer.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            }
        }

        assertThat(answers).isEqualTo(Map.of("members 200", 2 * ROUNDS, "issues 200", ROUNDS,
            "transfers 202", ROUNDS, "transfers 409", ROUNDS));
        assertThat(Collections.max(millis)).isLessThan(9000);
        assertThat(jdbc.queryForList("SELECT CONCAT(act_cd, ' ', COUNT(*)) FROM tb_adt_log_l GROUP BY act_cd", String.class))
            .containsExactlyInAnyOrder("MEMBER_SEARCH " + ROUNDS, "MEMBER_VIEW " + ROUNDS,
                "RETURN_RETRY_REQUESTED " + 2 * ROUNDS, "RETURN_RETRY_ACCEPTED " + ROUNDS, "RETURN_RETRY_FAILED " + ROUNDS);
        assertHashesLinked();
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

    /** @return 「주소 첫 부분 상태 코드」 */
    private String send(HttpClient client, long operatorId, String method, String path, List<Long> took) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/" + path))
            .method(method, method.equals("GET") ? BodyPublishers.noBody() : BodyPublishers.ofString("{\"reason\": \"test\"}"))
            .header("Content-Type", "application/json")
            .header("X-User-Id", String.valueOf(operatorId))
            .header("X-User-Role", "ADMIN")
            .header("X-Session-Id", SESSION_ID)
            .timeout(Duration.ofSeconds(30))
            .build();
        long startedAt = System.nanoTime();
        int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        took.add(Duration.ofNanos(System.nanoTime() - startedAt).toMillis());
        return path.split("[/?]")[0] + " " + status;
    }
}
