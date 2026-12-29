package com.br.admin.repository;

import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

/**
 * 관리자 로그인 상태. 해시 {@code admin:session:{sid}}에 operatorId와 지금 쓸 수 있는 갱신 토큰의 해시를 둔다.
 * 회원 세션({@code session:{userId}}, user-service)과 키가 겹치지 않는다.
 * 키는 로그인한 때부터 8시간 뒤에 사라지고, 갱신해도 그 시각을 바꾸지 않는다.
 */
@Repository
@RequiredArgsConstructor
public class OperatorSessionRepository {

    private static final String KEY_PREFIX = "admin:session:";

    /** KEYS: [1] 세션 키. ARGV: [1] operatorId, [2] refreshTokenHash, [3] 만료 시각(epoch ms) */
    private static final DefaultRedisScript<Long> SAVE_SCRIPT = new DefaultRedisScript<>(
        """
        redis.call('hset', KEYS[1], 'operatorId', ARGV[1], 'refreshTokenHash', ARGV[2])
        redis.call('pexpireat', KEYS[1], tonumber(ARGV[3]))
        return 1
        """,
        Long.class
    );

    /**
     * 갱신 토큰 교체. 해시가 다르면 이미 쓴 토큰이므로 같은 스크립트 안에서 로그인을 끝낸다.
     * KEYS: [1] 세션 키. ARGV: [1] operatorId, [2] 받은 토큰의 해시, [3] 새 토큰의 해시
     */
    private static final DefaultRedisScript<Long> ROTATE_SCRIPT = new DefaultRedisScript<>(
        """
        if redis.call('hget', KEYS[1], 'operatorId') ~= ARGV[1] then
            return 0
        end
        if redis.call('hget', KEYS[1], 'refreshTokenHash') ~= ARGV[2] then
            redis.call('del', KEYS[1])
            return -1
        end
        redis.call('hset', KEYS[1], 'refreshTokenHash', ARGV[3])
        return 1
        """,
        Long.class
    );

    /** KEYS: [1] 세션 키. ARGV: [1] operatorId. 다른 운영자의 로그인이면 지우지 않는다. */
    private static final DefaultRedisScript<Long> DELETE_OWNED_SCRIPT = new DefaultRedisScript<>(
        """
        if redis.call('hget', KEYS[1], 'operatorId') ~= ARGV[1] then
            return 0
        end
        return redis.call('del', KEYS[1])
        """,
        Long.class
    );

    private final StringRedisTemplate valkey;

    public void save(String sessionId, long operatorId, String refreshTokenHash, Instant expiresAt) {
        valkey.execute(SAVE_SCRIPT, List.of(key(sessionId)),
            String.valueOf(operatorId), refreshTokenHash, String.valueOf(expiresAt.toEpochMilli()));
    }

    /** 이 운영자의 로그인이 아직 살아 있는지 */
    public boolean exists(String sessionId, long operatorId) {
        Object owner = valkey.opsForHash().get(key(sessionId), "operatorId");
        return String.valueOf(operatorId).equals(owner);
    }

    public RotateResult rotate(String sessionId, long operatorId, String usedTokenHash, String newTokenHash) {
        Long result = valkey.execute(ROTATE_SCRIPT, List.of(key(sessionId)),
            String.valueOf(operatorId), usedTokenHash, newTokenHash);
        if (Long.valueOf(1L).equals(result)) {
            return RotateResult.ROTATED;
        }
        return Long.valueOf(-1L).equals(result) ? RotateResult.REUSED : RotateResult.ENDED;
    }

    public void delete(String sessionId) {
        valkey.delete(key(sessionId));
    }

    /** 이 운영자의 로그인일 때만 지운다. */
    public void deleteOwned(String sessionId, long operatorId) {
        valkey.execute(DELETE_OWNED_SCRIPT, List.of(key(sessionId)), String.valueOf(operatorId));
    }

    private static String key(String sessionId) {
        return KEY_PREFIX + sessionId;
    }

    public enum RotateResult {
        ROTATED,
        /** 로그아웃했거나 기한이 지나 로그인이 없음 */
        ENDED,
        /** 이미 쓴 갱신 토큰이 다시 들어와 로그인을 끝냄 */
        REUSED
    }
}
