package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.br.admin.repository.OperatorSessionRepository;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 실제 MariaDB와 Valkey에, user-service 자리에는 INT-USR-06처럼 답하는 HTTP 서버를 둔다. */
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "SERVICE_TOKEN=it-service-token")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("회원 조회(API-ADM-03, 11)")
class MemberQueryIntegrationTest {

    private static final String MEMBERS = "/api/v1/admin/members";
    private static final String SESSION_ID = "it-session";
    private static final String SUMMARY = """
        "userId": 31, "loginIdMasked": "do*********", "nameMasked": "시*원", "phoneMasked": "010-****-0000",
        "status": "PENDING", "identityVerified": true, "primaryAccountSet": false, "createdAt": "2026-12-28T00:15:00Z",
        "name": "rawprobe", "ciHash": "rawprobe"
        """;
    private static final String FOUND = "{\"items\": [{" + SUMMARY + "}]}";
    private static final String DETAIL = "{\"member\": {" + SUMMARY + """
        , "pinLocked": false, "signupStep": "ACCOUNT", "pendingExpiresAt": "2027-01-04T00:15:00Z"}}
        """;
    private static final String NOT_FOUND = """
        {"code": "MEMBER_NOT_FOUND", "message": "회원을 찾을 수 없어요.", "fieldErrors": [], "details": {}, "traceId": "t"}
        """;

    private static ExecutorService userThreads;
    private static HttpServer user;
    private static volatile HttpHandler userAnswer;
    private static final List<String> USER_CALLS = new ArrayList<>();

    @LocalServerPort
    private int port;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OperatorSessionRepository sessions;
    @Autowired
    private HikariDataSource pool;

    @DynamicPropertySource
    static void userAddress(DynamicPropertyRegistry registry) {
        registry.add("USER_URL", () -> "http://localhost:" + user.getAddress().getPort());
        // 30초마다 도는 상태 확인이 USER_CALLS에 섞이지 않게 다른 곳을 부르게 한다
        registry.add("br.service-health.urls.user", () -> "http://localhost:1/actuator/health");
    }

    @BeforeAll
    static void user를_띄운다() throws IOException {
        userThreads = Executors.newCachedThreadPool();
        startUser(0);
    }

    @AfterAll
    static void user를_끈다() {
        user.stop(0);
        userThreads.shutdownNow();
    }

    @BeforeEach
    void 운영자와_기록을_비운다() {
        jdbc.update("DELETE FROM tb_adt_log_l");
        jdbc.update("DELETE FROM tb_optr_m");
        USER_CALLS.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "RISK_MANAGER", "VIEWER"})
    void 세_역할_모두_검색하고_상세를_보며_명세의_칸만_받는다(String role) throws Exception {
        long operatorId = login(role);
        List<Long> recordedBeforeAnswer = new ArrayList<>();
        answer(exchange -> {
            recordedBeforeAnswer.add(countLogs());
            reply(exchange, 200, exchange.getRequestURI().getQuery().startsWith("q=") ? FOUND : DETAIL);
        });

        MockHttpServletResponse found = call(operatorId, get(MEMBERS).param("q", "dowon"));
        MockHttpServletResponse detail = call(operatorId, get(MEMBERS + "/31"));

        assertThat(found.getStatus()).isEqualTo(200);
        assertThat(JsonPath.<Map<String, Object>>read(body(found), "$.items[0]")).containsOnlyKeys(
            "userId", "loginIdMasked", "nameMasked", "phoneMasked", "status", "identityVerified", "primaryAccountSet", "createdAt")
            .containsEntry("status", "PENDING").containsEntry("createdAt", "2026-12-28T00:15:00Z");
        assertThat(detail.getStatus()).isEqualTo(200);
        assertThat(JsonPath.<Map<String, Object>>read(body(detail), "$.member")).containsOnlyKeys(
            "userId", "loginIdMasked", "nameMasked", "phoneMasked", "status", "identityVerified", "primaryAccountSet", "createdAt",
            "pinLocked", "signupStep", "pendingExpiresAt")
            .containsEntry("signupStep", "ACCOUNT").containsEntry("pendingExpiresAt", "2027-01-04T00:15:00Z");
        assertThat(body(found) + body(detail)).doesNotContain("rawprobe");

        // user가 답한 뒤에 기록한다
        assertThat(recordedBeforeAnswer).containsExactly(0L, 1L);
        assertThat(logs()).containsExactly(
            operatorId + "|MEMBER_SEARCH|LIST|FOUND|[\"q\"]",
            operatorId + "|MEMBER_VIEW|31|FOUND|null");
    }

    @Test
    void 가린_값이_없는_회원도_칸을_빼지_않고_null로_준다() throws Exception {
        long operatorId = login("VIEWER");
        answer(exchange -> reply(exchange, 200, """
            {"member": {"userId": 31, "loginIdMasked": null, "nameMasked": null, "phoneMasked": null, "status": "EXPIRED",
             "identityVerified": false, "primaryAccountSet": false, "pinLocked": false, "signupStep": null,
             "pendingExpiresAt": null, "createdAt": "2026-12-01T00:00:00Z"}}
            """));

        assertThat(JsonPath.<Map<String, Object>>read(body(call(operatorId, get(MEMBERS + "/31"))), "$.member"))
            .containsEntry("nameMasked", null).containsEntry("signupStep", null).containsEntry("status", "EXPIRED");
    }

    @Test
    void 결과가_0건이면_빈_목록을_주고_기록한다() throws Exception {
        long operatorId = login("VIEWER");
        answer(exchange -> reply(exchange, 200, "{\"items\": []}"));

        MockHttpServletResponse response = call(operatorId, get(MEMBERS).param("q", "nobody"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(JsonPath.<List<Object>>read(body(response), "$.items")).isEmpty();
        assertThat(logs()).containsExactly(operatorId + "|MEMBER_SEARCH|LIST|NOT_FOUND|[\"q\"]");
    }

    @Test
    void 없는_회원의_상세는_404이고_기록한다() throws Exception {
        long operatorId = login("VIEWER");
        answer(exchange -> reply(exchange, 404, NOT_FOUND));

        assertCode(call(operatorId, get(MEMBERS + "/999")), 404, "MEMBER_NOT_FOUND");
        assertThat(logs()).containsExactly(operatorId + "|MEMBER_VIEW|999|NOT_FOUND|null");
    }

    @Test
    void 검색어는_앞뒤_빈칸만_지워_그대로_넘기고_로그와_기록에_남기지_않는다(CapturedOutput output) throws Exception {
        long operatorId = login("ADMIN");
        String q = "leakprobe+a&b=1%20{x} 가";
        answer(exchange -> reply(exchange, 200, "{\"items\": []}"));
        call(operatorId, get(MEMBERS).param("q", "  " + q + " "));
        answer(exchange -> reply(exchange, 500, "{}"));
        call(operatorId, get(MEMBERS).param("q", q));
        answer(HttpExchange::close);
        call(operatorId, get(MEMBERS).param("q", q));
        answer(exchange -> reply(exchange, 200, "{\"items\": \"leakprobe\"}"));
        call(operatorId, get(MEMBERS).param("q", q));

        assertThat(USER_CALLS).isNotEmpty().allMatch(("GET /internal/admin/users q=" + q + " it-service-token it-trace")::equals);
        assertThat(output).contains("내부 호출 실패", "UPSTREAM_UNAVAILABLE", "내부 호출 응답을 읽지 못함").doesNotContain("leakprobe");
        assertThat(jdbc.queryForList("SELECT CONCAT_WS('|', trgt_id, dtl_cn, rsn_cn) FROM tb_adt_log_l", String.class))
            .hasSize(1).noneMatch(row -> row.contains("leakprobe"));
    }

    @ParameterizedTest
    @CsvSource({
        "500, INTERNAL_ERROR, 503, UPSTREAM_UNAVAILABLE",
        "503, UPSTREAM_UNAVAILABLE, 503, UPSTREAM_UNAVAILABLE",
        // 운영자의 로그인이 아니라 서비스 토큰이 틀린 것이라 401로 주지 않는다
        "401, UNAUTHENTICATED, 503, UPSTREAM_UNAVAILABLE",
        // 답에 items와 member가 없다. 0건이나 없는 회원으로 보이면 안 된다
        "200, NOTHING, 500, INTERNAL_ERROR"
    })
    void user가_제대로_답하지_않으면_0건과_구분되는_오류이고_기록하지_않는다(
        int userStatus, String userCode, int status, String code
    ) throws Exception {
        long operatorId = login("ADMIN");
        answer(exchange -> reply(exchange, userStatus, "{\"code\": \"" + userCode + "\"}"));

        assertCode(call(operatorId, get(MEMBERS).param("q", "dowon")), status, code);
        assertCode(call(operatorId, get(MEMBERS + "/31")), status, code);
        assertThat(logs()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"200, ''", "200, null", "204, ''"})
    void user가_빈_답을_주면_500이고_기록하지_않는다(int userStatus, String userBody) throws Exception {
        long operatorId = login("ADMIN");
        answer(exchange -> reply(exchange, userStatus, userBody));

        assertCode(call(operatorId, get(MEMBERS).param("q", "dowon")), 500, "INTERNAL_ERROR");
        assertCode(call(operatorId, get(MEMBERS + "/31")), 500, "INTERNAL_ERROR");
        assertThat(logs()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"400, VALIDATION_FAILED", "404, NOT_FOUND"})
    void user가_없는_회원이_아닌_다른_까닭으로_거절하면_기록하지_않는다(int userStatus, String userCode) throws Exception {
        long operatorId = login("ADMIN");
        answer(exchange -> reply(exchange, userStatus, NOT_FOUND.replace("MEMBER_NOT_FOUND", userCode)));

        assertCode(call(operatorId, get(MEMBERS + "/31")), userStatus, userCode);
        assertThat(logs()).isEmpty();
    }

    /** 글자를 푸는 것은 Tomcat이라 MockMvc로는 볼 수 없어 실제 서버에 보낸다. */
    @Test
    void 글자가_깨진_검색어는_400이고_로그에_남기지_않는다(CapturedOutput output) throws Exception {
        long operatorId = login("ADMIN");
        answer(exchange -> reply(exchange, 200, FOUND));

        HttpResponse<String> response;
        try (HttpClient client = HttpClient.newHttpClient()) {
            response = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + MEMBERS + "?q=leakprobe%FF"))
                    .header("X-User-Id", String.valueOf(operatorId))
                    .header("X-User-Role", "ADMIN")
                    .header("X-Session-Id", SESSION_ID)
                    .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("VALIDATION_FAILED");
        assertThat(output).contains("VALIDATION_FAILED").doesNotContain("leakprobe");
        assertThat(USER_CALLS).isEmpty();
        assertThat(logs()).isEmpty();
    }

    @Test
    void user가_늦거나_연결되지_않으면_503이고_로그에서_까닭을_구분한다(CapturedOutput output) throws Exception {
        long operatorId = login("ADMIN");
        answer(exchange -> {
            sleep(5000);
            exchange.close();
        });
        long startedAt = System.nanoTime();
        assertCode(call(operatorId, get(MEMBERS + "/31")), 503, "UPSTREAM_UNAVAILABLE");
        assertTook(startedAt, 4);
        assertThat(USER_CALLS).as("다시 부르지 않는다").hasSize(1);

        int port = user.getAddress().getPort();
        user.stop(0);
        try {
            assertCode(call(operatorId, get(MEMBERS + "/31")), 503, "UPSTREAM_UNAVAILABLE");
        } finally {
            startUser(port);
        }

        assertThat(output).contains("SocketTimeoutException", "ConnectException");
        assertThat(logs()).isEmpty();
    }

    @Test
    void 기록하지_못하면_찾은_결과도_없는_회원도_주지_않는다() throws Exception {
        long operatorId = login("ADMIN");
        jdbc.execute("ALTER TABLE tb_adt_log_l ADD CONSTRAINT it_no_insert CHECK (frst_rgtr_id = '')");
        try {
            answer(exchange -> reply(exchange, 200, DETAIL));
            MockHttpServletResponse found = call(operatorId, get(MEMBERS + "/31"));
            assertCode(found, 503, "AUDIT_LOG_FAILED");
            assertThat(body(found)).doesNotContain("시*원");

            answer(exchange -> reply(exchange, 404, NOT_FOUND));
            assertCode(call(operatorId, get(MEMBERS + "/999")), 503, "AUDIT_LOG_FAILED");
        } finally {
            jdbc.execute("ALTER TABLE tb_adt_log_l DROP CONSTRAINT it_no_insert");
        }
    }

    @Test
    void DB_연결이_모두_쓰이는_중이면_gateway의_10초_안에_실패로_답한다() throws Exception {
        long operatorId = login("ADMIN");
        List<Connection> held = new ArrayList<>();
        try {
            // 로그인 확인은 됐고, user가 답하는 사이에 연결이 모두 쓰인다
            answer(exchange -> {
                holdAllConnections(held);
                reply(exchange, 200, DETAIL);
            });
            long startedAt = System.nanoTime();
            assertCode(call(operatorId, get(MEMBERS + "/31")), 503, "AUDIT_LOG_FAILED");
            assertTook(startedAt, 8);

            // 처음부터 연결이 없으면 로그인 확인에서 끝나고 user를 부르지 않는다
            USER_CALLS.clear();
            startedAt = System.nanoTime();
            assertCode(call(operatorId, get(MEMBERS + "/31")), 500, "INTERNAL_ERROR");
            assertTook(startedAt, 8);
            assertThat(USER_CALLS).isEmpty();
        } finally {
            for (Connection connection : held) {
                connection.close();
            }
        }
        assertThat(logs()).isEmpty();
    }

    @Test
    void 검색어가_없거나_회원번호가_맞지_않으면_400이고_user를_부르지_않는다(CapturedOutput output) throws Exception {
        long operatorId = login("ADMIN");
        answer(exchange -> reply(exchange, 200, FOUND));

        assertCode(call(operatorId, get(MEMBERS)), 400, "VALIDATION_FAILED");
        assertCode(call(operatorId, get(MEMBERS).param("q", "  ")), 400, "VALIDATION_FAILED");
        assertCode(call(operatorId, get(MEMBERS + "/0")), 400, "VALIDATION_FAILED");
        assertCode(call(operatorId, get(MEMBERS + "/leakprobe")), 400, "VALIDATION_FAILED");
        assertThat(output).contains("userId").doesNotContain("leakprobe");
        assertThat(USER_CALLS).isEmpty();
        assertThat(logs()).isEmpty();
    }

    private static void startUser(int port) throws IOException {
        user = HttpServer.create(new InetSocketAddress("localhost", port), 0);
        user.setExecutor(userThreads);
        user.createContext("/", exchange -> {
            USER_CALLS.add(String.join(" ", exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getQuery(), exchange.getRequestHeaders().getFirst("X-Service-Token"),
                exchange.getRequestHeaders().getFirst("X-Trace-Id")));
            userAnswer.handle(exchange);
        });
        user.start();
    }

    private static void answer(HttpHandler handler) {
        userAnswer = handler;
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void holdAllConnections(List<Connection> held) {
        try {
            while (held.size() < pool.getMaximumPoolSize()) {
                held.add(pool.getConnection());
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private long login(String role) {
        jdbc.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES ('it-member', 'not-a-hash', '시험운영자', ?, 'ACTIVE', CURRENT_TIMESTAMP(3))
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

    private long countLogs() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tb_adt_log_l", Long.class);
    }

    /** 운영자|행위|대상|결과|쓴 조건 */
    private List<String> logs() {
        return jdbc.query("SELECT optr_sn, act_cd, trgt_id, dtl_cn FROM tb_adt_log_l ORDER BY sn", (rs, n) -> {
            Map<String, Object> detail = JsonPath.read(rs.getString(4), "$");
            assertThat(detail).containsEntry("traceId", "it-trace");
            return String.join("|", rs.getString(1), rs.getString(2), rs.getString(3),
                String.valueOf(detail.get("result")), String.valueOf(detail.get("filters")));
        });
    }

    private static void assertTook(long startedAt, int maxSeconds) {
        Duration took = Duration.ofNanos(System.nanoTime() - startedAt);
        assertThat(took).isLessThan(Duration.ofSeconds(maxSeconds));
    }

    private static String body(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private static void assertCode(MockHttpServletResponse response, int status, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(JsonPath.<String>read(body(response), "$.code")).isEqualTo(code);
    }
}
