package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.br.admin.entity.AuditLog;
import com.br.admin.repository.AuditLogRepository;
import com.br.admin.service.AdminErrorCode;
import com.br.admin.service.AuditEntry;
import com.br.admin.service.AuditEntry.ContractFilter;
import com.br.admin.service.AuditEntry.ReturnRetryCause;
import com.br.admin.service.AuditEntry.ViewResult;
import com.br.admin.service.AuditLogService;
import com.br.common.error.BusinessException;
import com.br.common.web.TraceIdFilter;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/** 배포와 같이 표는 다른 계정이 만들고, 서비스는 감사 기록을 고치거나 지울 수 없는 admin_app으로 붙는다. */
@ActiveProfiles("test")
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("활동 기록 저장(F-ADM-07)")
class AuditLogIntegrationTest {

    private static final String TRACE_ID = "it-trace-1";

    @Autowired
    private AuditLogService service;
    @Autowired
    private AuditLogRepository repository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JsonMapper jsonMapper;
    /** 서비스가 쓰는 admin_app 계정 */
    @Autowired
    private JdbcTemplate app;
    @Autowired
    private HikariDataSource pool;
    @Autowired
    private MariaDBContainer mariaDb;

    private JdbcTemplate root;
    private long operatorId;

    @BeforeEach
    void 기록을_비우고_운영자를_넣는다() {
        root = new JdbcTemplate(new DriverManagerDataSource(mariaDb.getJdbcUrl(), "root", mariaDb.getPassword()));
        root.update("DELETE FROM tb_adt_log_l");
        root.update("DELETE FROM tb_optr_m");
        root.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES ('it-audit', 'not-a-hash', '시험운영자', 'ADMIN', 'ACTIVE', CURRENT_TIMESTAMP(3))
            """);
        operatorId = root.queryForObject("SELECT sn FROM tb_optr_m", Long.class);
        MDC.put(TraceIdFilter.MDC_KEY, TRACE_ID);
    }

    @AfterEach
    void traceId를_지운다() {
        MDC.remove(TraceIdFilter.MDC_KEY);
    }

    @Test
    void 행위마다_명세에_정한_칸과_상세_내용으로_저장한다() {
        service.record(AuditEntry.memberSearch(operatorId, false));
        service.record(AuditEntry.memberView(operatorId, 31L, true));
        service.record(AuditEntry.contractSearch(operatorId,
            List.of(ContractFilter.TO, ContractFilter.CONTRACT_NO, ContractFilter.TO), true));
        service.record(AuditEntry.contractSearch(operatorId, Set.of(), true));
        service.record(AuditEntry.contractView(operatorId, 41L, ViewResult.PARTIAL));
        service.record(AuditEntry.transferFound(operatorId, 51L));
        service.record(AuditEntry.transferNotFound(operatorId));
        service.record(AuditEntry.returnRetryRequested(operatorId, 51L, "계좌 정지를 풀었다고 확인"));
        service.record(AuditEntry.returnRetryAccepted(operatorId, 51L));
        for (ReturnRetryCause cause : ReturnRetryCause.values()) {
            service.record(AuditEntry.returnRetryNotAccepted(operatorId, 51L, cause));
        }

        String trace = "\"traceId\":\"" + TRACE_ID + "\"}";
        assertThat(root.query(
            "SELECT act_cd, trgt_type_cd, trgt_id, dtl_cn, rsn_cn FROM tb_adt_log_l ORDER BY sn",
            (rs, n) -> String.join("|", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                String.valueOf(rs.getString(5)))))
            .containsExactly(
                "MEMBER_SEARCH|MEMBER|LIST|{\"filters\":[\"q\"],\"result\":\"NOT_FOUND\"," + trace + "|null",
                "MEMBER_VIEW|MEMBER|31|{\"result\":\"FOUND\"," + trace + "|null",
                "CONTRACT_SEARCH|CONTRACT|LIST|{\"filters\":[\"contractNo\",\"to\"],\"result\":\"FOUND\"," + trace + "|null",
                "CONTRACT_SEARCH|CONTRACT|LIST|{\"filters\":[],\"result\":\"FOUND\"," + trace + "|null",
                "CONTRACT_VIEW|CONTRACT|41|{\"result\":\"PARTIAL\"," + trace + "|null",
                "TRANSFER_VIEW|TRANSFER|51|{\"result\":\"FOUND\"," + trace + "|null",
                "TRANSFER_VIEW|TRANSFER|LIST|{\"result\":\"NOT_FOUND\"," + trace + "|null",
                "RETURN_RETRY_REQUESTED|TRANSFER|51|{" + trace + "|계좌 정지를 풀었다고 확인",
                "RETURN_RETRY_ACCEPTED|TRANSFER|51|{" + trace + "|null",
                "RETURN_RETRY_FAILED|TRANSFER|51|{\"cause\":\"INVALID_STATE\"," + trace + "|null",
                "RETURN_RETRY_FAILED|TRANSFER|51|{\"cause\":\"TRADE_503\"," + trace + "|null",
                "RETURN_RETRY_FAILED|TRANSFER|51|{\"cause\":\"CONNECT_FAILED\"," + trace + "|null",
                "RETURN_RETRY_UNKNOWN|TRANSFER|51|{\"cause\":\"TIMEOUT\"," + trace + "|null",
                "RETURN_RETRY_UNKNOWN|TRANSFER|51|{\"cause\":\"TRADE_500\"," + trace + "|null");
    }

    @Test
    void 운영자_번호와_UTC_시각을_채우고_회원_번호는_비운다() {
        Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        long logId = service.record(AuditEntry.memberView(operatorId, 31L, true));
        Instant after = Instant.now();

        Map<String, Object> row = root.queryForMap("""
            SELECT actr_type_cd, actr_sn, optr_sn, frst_rgtr_id, last_mdfr_id, CAST(crt_dt AS CHAR) AS crt_dt
            FROM tb_adt_log_l WHERE sn = ?
            """, logId);
        assertThat(row).containsEntry("actr_type_cd", "OPERATOR")
            .containsEntry("actr_sn", null)
            .containsEntry("optr_sn", operatorId)
            .containsEntry("frst_rgtr_id", "OPTR:" + operatorId)
            .containsEntry("last_mdfr_id", "OPTR:" + operatorId);
        Instant saved = LocalDateTime.parse(row.get("crt_dt").toString().replace(' ', 'T')).toInstant(ZoneOffset.UTC);
        assertThat(saved).isBetween(before, after);
    }

    @Test
    void 저장한_값을_다시_읽어_해시가_맞고_중간을_고치면_어긋난다() {
        long first = service.record(AuditEntry.returnRetryRequested(operatorId, 51L, "한글 이유 😀"));
        long second = service.record(AuditEntry.returnRetryAccepted(operatorId, 51L));

        assertThat(brokenRows()).isEmpty();

        root.update("UPDATE tb_adt_log_l SET rsn_cn = '바꾼 이유' WHERE sn = ?", first);
        assertThat(brokenRows()).containsExactly(first);

        root.update("DELETE FROM tb_adt_log_l WHERE sn = ?", first);
        assertThat(brokenRows()).containsExactly(second);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "bfr_hash     | REPEAT('1', 64)",
        "actr_type_cd | 'SYSTEM'",
        "optr_sn      | (SELECT MAX(sn) FROM tb_optr_m)",
        "act_cd       | 'RETURN_RETRY_ACCEPTED'",
        "trgt_type_cd | 'MEMBER'",
        "trgt_id      | '52'",
        "dtl_cn       | '{}'",
        "rsn_cn       | '바꾼 이유'",
        "frst_rgtr_id | 'SVC:admin-service'",
        "crt_dt       | crt_dt + INTERVAL 1000 MICROSECOND"
    })
    void 해시에_넣은_칸은_하나만_고쳐도_드러난다(String column, String value) {
        root.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES ('it-other', 'not-a-hash', '다른운영자', 'ADMIN', 'ACTIVE', CURRENT_TIMESTAMP(3))
            """);
        long logId = service.record(AuditEntry.returnRetryRequested(operatorId, 51L, "처음 이유"));
        AuditLog saved = repository.findById(logId).orElseThrow();
        assertThat(saved.calculateHash()).isEqualTo(saved.getHash());

        updateWithoutChecks("UPDATE tb_adt_log_l SET " + column + " = " + value + " WHERE sn = " + logId);

        AuditLog changed = repository.findById(logId).orElseThrow();
        assertThat(changed.getHash()).isEqualTo(saved.getHash());
        assertThat(changed.calculateHash()).isNotEqualTo(changed.getHash());
    }

    @Test
    void DB_교착으로_취소된_저장은_다시_해서_남긴다() {
        // 연결마다 첫 저장을 교착 오류(1213)로 취소시킨다. 변수는 취소돼도 연결에 남는다
        root.execute("""
            CREATE TRIGGER it_deadlock BEFORE INSERT ON tb_adt_log_l FOR EACH ROW
            BEGIN
              IF @it_deadlock IS NULL THEN
                SET @it_deadlock = 1;
                SIGNAL SQLSTATE '40001' SET MYSQL_ERRNO = 1213, MESSAGE_TEXT = 'Deadlock found';
              END IF;
            END
            """);
        try {
            long logId = service.record(AuditEntry.memberSearch(operatorId, true));

            assertThat(root.queryForList("SELECT sn FROM tb_adt_log_l", Long.class)).containsExactly(logId);
            assertThat(brokenRows()).isEmpty();
        } finally {
            root.execute("DROP TRIGGER it_deadlock");
        }
    }

    @Test
    void 여러_서버가_동시에_저장해도_빠지거나_갈라지지_않는다() throws Exception {
        // 서버 둘을 흉내 낸다. 첫 저장은 둘 다 마지막 기록을 읽은 뒤에 이어 가게 해, 앞 해시가 반드시 한 번은 부딪힌다
        CyclicBarrier bothRead = new CyclicBarrier(2);
        AtomicInteger reads = new AtomicInteger();
        AuditLogService oneServer = serverMeetingAtFirstRead(bothRead, reads);
        AuditLogService otherServer = serverMeetingAtFirstRead(bothRead, reads);
        List<Callable<Long>> calls = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            AuditLogService server = i % 2 == 0 ? oneServer : otherServer;
            calls.add(() -> server.record(AuditEntry.memberSearch(operatorId, true)));
        }

        List<Long> saved = new ArrayList<>();
        ExecutorService threads = Executors.newFixedThreadPool(8);
        try {
            for (Future<Long> result : threads.invokeAll(calls)) {
                saved.add(result.get());
            }
        } finally {
            threads.shutdownNow();
        }

        assertThat(saved).hasSize(40).doesNotHaveDuplicates();
        assertThat(root.queryForObject("SELECT COUNT(*) FROM tb_adt_log_l", Long.class)).isEqualTo(40);
        assertThat(brokenRows()).isEmpty();
        // 마지막 기록은 저장을 해 볼 때마다 한 번 읽는다. 40번보다 많으면 부딪혀 다시 저장한 것이다
        assertThat(reads.get()).isGreaterThan(40);
    }

    @Test
    void DB_잠금을_오래_기다리면_그만하고_그_기록은_잠금이_풀려도_저장되지_않는다() throws Exception {
        long first = service.record(AuditEntry.memberSearch(operatorId, true));
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try (Connection blocker = DriverManager.getConnection(mariaDb.getJdbcUrl(), "root", mariaDb.getPassword())) {
            blocker.setAutoCommit(false);
            blocker.createStatement().executeQuery("SELECT sn FROM tb_adt_log_l FOR UPDATE");

            // DB의 잠금 대기 시간은 50초다. 같은 서버의 다음 저장도 함께 막히지 않아야 한다
            Callable<Duration> blocked = () -> {
                long startedAt = System.nanoTime();
                assertAuditLogFailed(() -> service.record(AuditEntry.memberView(operatorId, 31L, true)));
                return Duration.ofNanos(System.nanoTime() - startedAt);
            };
            for (Future<Duration> took : threads.invokeAll(List.of(blocked, blocked))) {
                assertThat(took.get()).isLessThan(Duration.ofSeconds(6));
            }
            // 잠금이 풀리기 전에 이미 DB에서 끝나 있어야 나중에 저장되지 않는다
            assertThat(root.queryForObject(
                "SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_state = 'LOCK WAIT'", Long.class)).isZero();
            blocker.rollback();
        } finally {
            threads.shutdownNow();
        }

        long next = service.record(AuditEntry.memberSearch(operatorId, true));
        assertThat(root.queryForList("SELECT sn FROM tb_adt_log_l ORDER BY sn", Long.class)).containsExactly(first, next);
        assertThat(brokenRows()).isEmpty();
    }

    @Test
    void DB_연결이_모두_쓰이는_중이면_3초쯤에_실패하고_연결이_돌아오면_저장된다() throws Exception {
        List<Connection> held = new ArrayList<>();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < pool.getMaximumPoolSize(); i++) {
                held.add(pool.getConnection());
            }
            // 둘째는 첫째가 끝나기를 기다린다. 함께 막혀도 gateway의 10초 안에 답해야 한다
            Callable<Duration> blocked = () -> {
                long startedAt = System.nanoTime();
                assertAuditLogFailed(() -> service.record(AuditEntry.memberView(operatorId, 31L, true)));
                return Duration.ofNanos(System.nanoTime() - startedAt);
            };
            for (Future<Duration> took : threads.invokeAll(List.of(blocked, blocked))) {
                assertThat(took.get()).isLessThan(Duration.ofSeconds(8));
            }
        } finally {
            threads.shutdownNow();
            for (Connection connection : held) {
                connection.close();
            }
        }

        long logId = service.record(AuditEntry.memberSearch(operatorId, true));
        assertThat(root.queryForList("SELECT sn FROM tb_adt_log_l", Long.class)).containsExactly(logId);
    }

    @Test
    void DB가_멈추면_연결을_확인하는_시간까지_합쳐_3초쯤에_실패한다() throws Exception {
        service.record(AuditEntry.memberSearch(operatorId, true));
        // 방금 쓴 연결은 0.5초 동안 확인 없이 다시 준다
        Thread.sleep(700);
        Duration took;
        mariaDb.getDockerClient().pauseContainerCmd(mariaDb.getContainerId()).exec();
        try {
            long startedAt = System.nanoTime();
            assertAuditLogFailed(() -> service.record(AuditEntry.memberView(operatorId, 31L, true)));
            took = Duration.ofNanos(System.nanoTime() - startedAt);
        } finally {
            mariaDb.getDockerClient().unpauseContainerCmd(mariaDb.getContainerId()).exec();
        }

        assertThat(took).isLessThan(Duration.ofMillis(4500));
        long logId = service.record(AuditEntry.memberSearch(operatorId, true));
        assertThat(root.queryForList("SELECT sn FROM tb_adt_log_l ORDER BY sn", Long.class)).hasSize(2).endsWith(logId);
    }

    @Test
    void 부른_쪽의_트랜잭션이_취소돼도_기록은_남는다() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            service.record(AuditEntry.memberSearch(operatorId, true));
            status.setRollbackOnly();
        });

        assertThat(root.queryForObject("SELECT COUNT(*) FROM tb_adt_log_l", Long.class)).isEqualTo(1);
    }

    @Test
    void 없는_운영자나_이유가_빈_재반환은_저장되지_않고_AUDIT_LOG_FAILED다(CapturedOutput output) {
        assertAuditLogFailed(() -> service.record(AuditEntry.memberSearch(operatorId + 1000, true)));
        assertAuditLogFailed(() -> service.record(AuditEntry.returnRetryRequested(operatorId, 51L, " ")));
        assertAuditLogFailed(() -> service.record(
            AuditEntry.returnRetryRequested(operatorId, 51L, "leakprobe".repeat(30))));

        assertThat(root.queryForObject("SELECT COUNT(*) FROM tb_adt_log_l", Long.class)).isZero();
        assertThat(output).contains("활동 기록을 저장하지 못함").doesNotContain("leakprobe");
    }

    @Test
    void 서비스의_DB_계정으로는_기록을_고치거나_지울_수_없다() {
        long logId = service.record(AuditEntry.memberSearch(operatorId, true));

        assertThat(app.queryForObject("SELECT CURRENT_USER()", String.class)).startsWith("admin_app@");
        assertThatThrownBy(() -> app.update("UPDATE tb_adt_log_l SET rsn_cn = '바꿈' WHERE sn = ?", logId))
            .rootCause().hasMessageContaining("command denied");
        assertThatThrownBy(() -> app.update("DELETE FROM tb_adt_log_l WHERE sn = ?", logId))
            .rootCause().hasMessageContaining("command denied");
    }

    /** 첫 저장에서 마지막 기록을 읽은 뒤, 다른 서버도 읽을 때까지 기다리는 서버 */
    private AuditLogService serverMeetingAtFirstRead(CyclicBarrier bothRead, AtomicInteger reads) {
        AtomicInteger ownReads = new AtomicInteger();
        AuditLogRepository meeting = new AuditLogRepository() {
            @Override
            public AuditLog save(AuditLog auditLog) {
                return repository.save(auditLog);
            }

            @Override
            public Optional<AuditLog> findById(Long id) {
                return repository.findById(id);
            }

            @Override
            public Optional<AuditLog> findFirstByOrderByIdDesc() {
                Optional<AuditLog> last = repository.findFirstByOrderByIdDesc();
                reads.incrementAndGet();
                if (ownReads.incrementAndGet() == 1) {
                    try {
                        bothRead.await(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException("다른 서버가 읽지 않음", e);
                    }
                }
                return last;
            }
        };
        return new AuditLogService(meeting, transactionManager, jsonMapper, Clock.systemUTC());
    }

    /** 한 칸만 고친 것을 보려고 CHECK를 잠시 끈다. */
    private void updateWithoutChecks(String sql) {
        SingleConnectionDataSource connection =
            new SingleConnectionDataSource(mariaDb.getJdbcUrl(), "root", mariaDb.getPassword(), true);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(connection);
            jdbc.execute("SET SESSION check_constraint_checks = 0");
            assertThat(jdbc.update(sql)).isEqualTo(1);
        } finally {
            connection.destroy();
        }
    }

    /** 앞 줄과 이어지지 않거나 저장된 값으로 계산한 해시가 다른 줄 */
    private List<Long> brokenRows() {
        List<Long> broken = new ArrayList<>();
        String previousHash = AuditLog.FIRST_PREVIOUS_HASH;
        for (long id : root.queryForList("SELECT sn FROM tb_adt_log_l ORDER BY sn", Long.class)) {
            AuditLog log = repository.findById(id).orElseThrow();
            if (!log.getPreviousHash().equals(previousHash) || !log.getHash().equals(log.calculateHash())) {
                broken.add(id);
            }
            previousHash = log.getHash();
        }
        return broken;
    }

    private static void assertAuditLogFailed(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.AUDIT_LOG_FAILED));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AdminAppAccountConfiguration {

        @Bean
        MariaDBContainer mariaDbContainer() {
            return new MariaDBContainer(DockerImageName.parse("mariadb:11.4"))
                .withUsername("root")
                .withInitScript("db/admin-app-user.sql");
        }

        @Bean
        DynamicPropertyRegistrar databaseProperties(MariaDBContainer mariaDb) {
            return registry -> {
                registry.add("spring.datasource.url", mariaDb::getJdbcUrl);
                registry.add("spring.datasource.username", () -> "admin_app");
                registry.add("spring.datasource.password", () -> "test-only");
                registry.add("spring.flyway.user", () -> "root");
                registry.add("spring.flyway.password", mariaDb::getPassword);
            };
        }
    }
}
