package com.br.admin.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.br.admin.repository.OperatorSessionRepository.RotateResult;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@DisplayName("관리자 로그인 상태 저장소(실제 Valkey)")
class OperatorSessionRepositoryTest {

    private static final long OPERATOR_ID = 7L;

    @Container
    private static final GenericContainer<?> VALKEY =
        new GenericContainer<>(DockerImageName.parse("valkey/valkey:8.1.13")).withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;
    private static OperatorSessionRepository repository;

    private String sid;

    @BeforeAll
    static void 연결한다() {
        connectionFactory = new LettuceConnectionFactory(VALKEY.getHost(), VALKEY.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        repository = new OperatorSessionRepository(redis);
    }

    @AfterAll
    static void 연결을_닫는다() {
        connectionFactory.destroy();
    }

    @BeforeEach
    void 로그인을_하나_저장한다() {
        sid = UUID.randomUUID().toString();
        repository.save(sid, OPERATOR_ID, "hash-1", Instant.now().plus(Duration.ofHours(8)));
    }

    @Test
    void 저장한_운영자의_로그인만_살아_있다() {
        assertThat(repository.exists(sid, OPERATOR_ID)).isTrue();
        assertThat(repository.exists(sid, 8L)).isFalse();
        assertThat(repository.exists("no-such-sid", OPERATOR_ID)).isFalse();
    }

    @Test
    void 기한이_지나면_로그인이_사라진다() {
        repository.save(sid, OPERATOR_ID, "hash-1", Instant.now().minusSeconds(1));

        assertThat(repository.exists(sid, OPERATOR_ID)).isFalse();
        assertThat(repository.rotate(sid, OPERATOR_ID, "hash-1", "hash-2")).isEqualTo(RotateResult.ENDED);
    }

    @Test
    void 갱신해도_기한은_늘어나지_않는다() {
        String key = "admin:session:" + sid;
        redis.expire(key, Duration.ofSeconds(100));

        assertThat(repository.rotate(sid, OPERATOR_ID, "hash-1", "hash-2")).isEqualTo(RotateResult.ROTATED);

        assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(1L, 100L);
    }

    @Test
    void 이미_쓴_토큰이_다시_오면_로그인을_끝낸다() {
        repository.rotate(sid, OPERATOR_ID, "hash-1", "hash-2");

        assertThat(repository.rotate(sid, OPERATOR_ID, "hash-1", "hash-3")).isEqualTo(RotateResult.REUSED);

        assertThat(repository.exists(sid, OPERATOR_ID)).isFalse();
        assertThat(repository.rotate(sid, OPERATOR_ID, "hash-2", "hash-4")).isEqualTo(RotateResult.ENDED);
    }

    @Test
    void 다른_운영자_번호로는_갱신하지_못하고_로그인도_그대로다() {
        assertThat(repository.rotate(sid, 8L, "hash-1", "hash-2")).isEqualTo(RotateResult.ENDED);
        assertThat(repository.exists(sid, OPERATOR_ID)).isTrue();
    }

    @Test
    void 주인이_맞을_때만_로그인을_지운다() {
        repository.deleteOwned(sid, 8L);
        assertThat(repository.exists(sid, OPERATOR_ID)).isTrue();

        repository.deleteOwned(sid, OPERATOR_ID);
        assertThat(repository.exists(sid, OPERATOR_ID)).isFalse();
    }

    @Test
    void 지운_로그인은_갱신해도_되살아나지_않고_또_지워도_된다() {
        repository.delete(sid);
        repository.delete(sid);

        assertThat(repository.rotate(sid, OPERATOR_ID, "hash-1", "hash-2")).isEqualTo(RotateResult.ENDED);
        assertThat(repository.exists(sid, OPERATOR_ID)).isFalse();
    }

    @Test
    void 같은_토큰이_동시에_두_번_오면_하나만_바꾸고_로그인을_끝낸다() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Callable<RotateResult>> calls = List.of(
                () -> rotateTogether(start, "hash-a"),
                () -> rotateTogether(start, "hash-b"));
            List<Future<RotateResult>> results = pool.invokeAll(calls, 10, TimeUnit.SECONDS);

            assertThat(List.of(results.get(0).get(), results.get(1).get()))
                .containsExactlyInAnyOrder(RotateResult.ROTATED, RotateResult.REUSED);
        }
        assertThat(repository.exists(sid, OPERATOR_ID)).isFalse();
    }

    @Test
    void Valkey에_연결하지_못하면_DataAccessException이_난다() {
        LettuceConnectionFactory closed = new LettuceConnectionFactory(
            new RedisStandaloneConfiguration("localhost", 1),
            LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(1)).build());
        closed.afterPropertiesSet();
        try {
            OperatorSessionRepository down = new OperatorSessionRepository(new StringRedisTemplate(closed));

            assertThatThrownBy(() -> down.exists(sid, OPERATOR_ID)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> down.rotate(sid, OPERATOR_ID, "hash-1", "hash-2"))
                .isInstanceOf(DataAccessException.class);
        } finally {
            closed.destroy();
        }
    }

    private RotateResult rotateTogether(CyclicBarrier start, String newHash) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return repository.rotate(sid, OPERATOR_ID, "hash-1", newHash);
    }
}
