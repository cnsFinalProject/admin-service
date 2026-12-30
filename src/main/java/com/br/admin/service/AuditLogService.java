package com.br.admin.service;

import com.br.admin.entity.AuditLog;
import com.br.admin.repository.AuditLogRepository;
import com.br.common.error.BusinessException;
import com.br.common.web.TraceIdFilter;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 운영자의 활동 기록을 저장한다(F-ADM-07).
 *
 * <p>조회는 「맡은 서비스에서 조회 → record → 결과를 줌」, 재반환은 「recordBefore → 실행 → 결과를 recordBefore」 순서로 부른다.
 * 맡은 서비스가 답하지 않아 실패한 조회는 남기지 않는다.
 *
 * <p>트랜잭션 밖에서 부른다. 기록은 새 트랜잭션에서 저장하므로, 안에서 부르면 요청 하나가 DB 연결을 두 개 쓴다.
 */
@Slf4j
@Service
public class AuditLogService {

    /** 다른 admin 서버와 부딪혀 저장되지 않았을 때 해 보는 횟수(처음 포함) */
    static final int MAX_ATTEMPTS = 20;
    /**
     * 앞 저장을 기다리는 시간과 다시 하는 시간까지 합친 제한. 저장마다 남은 시간을 트랜잭션 제한으로 걸어,
     * SQL이 DB 잠금을 기다리는 중이어도 DB가 끊고 취소한다. 제한은 초 단위로 올림해 걸어 1초쯤 넘을 수 있다.
     * DB 연결을 얻으려고 기다리는 시간은 따로다(application.yaml의 connection-timeout, 3초). DB의 답이 끊긴 경우는 막지 못한다.
     */
    static final Duration TIME_LIMIT = Duration.ofSeconds(3);
    /** recordBefore에서 DB 연결을 얻은 뒤 저장에 쓰는 시간 */
    private static final int STRICT_TRANSACTION_SECONDS = 1;

    private final AuditLogRepository auditLogRepository;
    private final PlatformTransactionManager transactionManager;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    /** 한 서버 안에서는 차례로 저장해 서로 부딪히지 않게 한다. */
    private final ReentrantLock writeLock = new ReentrantLock(true);

    public AuditLogService(AuditLogRepository auditLogRepository, PlatformTransactionManager transactionManager,
                           JsonMapper jsonMapper, Clock clock) {
        this.auditLogRepository = auditLogRepository;
        this.transactionManager = transactionManager;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * @return 기록번호(logId). 계약 상세(API-ADM-12)에만 보여 준다
     * @throws BusinessException 저장하지 못하면 503 AUDIT_LOG_FAILED. 부른 쪽은 결과를 주거나 실행하면 안 된다
     */
    public long record(AuditEntry entry) {
        return record(entry, System.nanoTime() + TIME_LIMIT.toNanos(), false);
    }

    /**
     * 정한 때가 지나면 저장을 시작하지 않는다. 응답까지 걸리는 시간을 제한해야 하는 재반환만 쓴다.
     * DB 연결을 기다리다 정한 때가 지나도 저장하지 않으므로, 실패했으면 기록도 남지 않는다.
     * 늦어도 정한 때에서 DB 연결 대기 시간(3초)이 지나면 끝난다.
     *
     * @param deadline System.nanoTime 기준
     * @throws BusinessException 저장하지 못하면 503 AUDIT_LOG_FAILED
     */
    public long recordBefore(AuditEntry entry, long deadline) {
        return record(entry, deadline, true);
    }

    private long record(AuditEntry entry, long deadline, boolean strict) {
        String detail = detailJson(entry);
        if (!lock(deadline)) {
            log.error("활동 기록을 저장하지 못함(앞 저장이 끝나지 않음): action={}, operatorId={}", entry.getAction(), entry.getOperatorId());
            throw new BusinessException(AdminErrorCode.AUDIT_LOG_FAILED);
        }
        try {
            return saveWithRetry(entry, detail, deadline, strict);
        } catch (DataAccessException | TransactionException e) {
            log.error("활동 기록을 저장하지 못함: action={}, operatorId={}", entry.getAction(), entry.getOperatorId(), e);
            throw new BusinessException(AdminErrorCode.AUDIT_LOG_FAILED);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 앞 해시는 유일해서, 다른 서버가 같은 기록 뒤에 먼저 이으면 중복 오류가 난다. 동시에 저장하다 교착으로 취소될 수도 있다.
     * 둘 다 저장되지 않은 것이 확실하므로 마지막 기록부터 다시 읽어 저장한다.
     */
    private long saveWithRetry(AuditEntry entry, String detail, long deadline, boolean strict) {
        for (int attempt = 1; ; attempt++) {
            try {
                if (strict) {
                    requireTimeLeft(deadline);
                }
                return newTransaction(deadline, strict).execute(status -> {
                    if (strict) {
                        requireTimeLeft(deadline);
                    }
                    return append(entry, detail);
                });
            } catch (DataIntegrityViolationException | PessimisticLockingFailureException e) {
                boolean timeOver = System.nanoTime() - deadline >= 0;
                if (!isCollision(e) || attempt == MAX_ATTEMPTS || timeOver) {
                    throw e;
                }
                log.info("다른 활동 기록과 부딪혀 다시 함: attempt={}", attempt);
            }
        }
    }

    /** 돌아왔을 때 이미 저장이 끝나 있어야 한다. 부른 쪽의 트랜잭션이 취소돼도 기록은 남는다. */
    private TransactionTemplate newTransaction(long deadline, boolean strict) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        double secondsLeft = (deadline - System.nanoTime()) / 1e9;
        transaction.setTimeout(strict ? STRICT_TRANSACTION_SECONDS : Math.max(1, (int) Math.ceil(secondsLeft)));
        return transaction;
    }

    private static void requireTimeLeft(long deadline) {
        if (System.nanoTime() - deadline >= 0) {
            throw new TransactionTimedOutException("정한 시간 안에 활동 기록을 저장하지 못함");
        }
    }

    /** 유일 제약과 DB 잠금(교착)에 걸린 것만 다시 한다. CHECK나 FK에 걸린 기록은 다시 해도 저장되지 않는다. */
    private static boolean isCollision(DataAccessException e) {
        return e instanceof PessimisticLockingFailureException
            || e.getCause() instanceof ConstraintViolationException cause && cause.getKind() == ConstraintKind.UNIQUE;
    }

    private long append(AuditEntry entry, String detail) {
        String previousHash = auditLogRepository.findFirstByOrderByIdDesc()
            .map(AuditLog::getHash)
            .orElse(AuditLog.FIRST_PREVIOUS_HASH);
        return auditLogRepository.save(AuditLog.builder()
            .previousHash(previousHash)
            .operatorId(entry.getOperatorId())
            .action(entry.getAction())
            .targetId(entry.getTargetId())
            .detail(detail)
            .reason(entry.getReason())
            .createdAt(clock.instant())
            .build()).getId();
    }

    private String detailJson(AuditEntry entry) {
        Map<String, Object> detail = new TreeMap<>(entry.getDetail());
        detail.put("traceId", TraceIdFilter.current());
        return jsonMapper.writeValueAsString(detail);
    }

    private boolean lock(long deadline) {
        try {
            return writeLock.tryLock(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
