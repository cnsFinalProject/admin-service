package com.br.admin.service;

import com.br.admin.entity.AuditLog;
import com.br.admin.repository.AuditLogRepository;
import com.br.common.error.BusinessException;
import com.br.common.web.TraceIdFilter;
import java.time.Clock;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 운영자의 활동 기록을 저장한다(F-ADM-07).
 *
 * <p>조회는 「맡은 서비스에서 조회 → record → 결과를 줌」, 재반환은 「record → 실행 → 결과를 record」 순서로 부른다.
 * 맡은 서비스가 답하지 않아 실패한 조회는 남기지 않는다.
 */
@Slf4j
@Service
public class AuditLogService {

    /** 다른 admin 서버가 먼저 저장해 앞 기록이 바뀌었을 때 다시 해 보는 횟수(처음 포함) */
    static final int MAX_ATTEMPTS = 20;
    static final long LOCK_WAIT_SECONDS = 3;

    private final AuditLogRepository auditLogRepository;
    private final TransactionTemplate newTransaction;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    /** 한 서버 안에서는 차례로 저장해 서로 부딪히지 않게 한다. */
    private final ReentrantLock writeLock = new ReentrantLock(true);

    public AuditLogService(AuditLogRepository auditLogRepository, PlatformTransactionManager transactionManager,
                           JsonMapper jsonMapper, Clock clock) {
        this.auditLogRepository = auditLogRepository;
        this.newTransaction = new TransactionTemplate(transactionManager);
        // 돌아왔을 때 이미 저장이 끝나 있어야 한다. 부른 쪽의 트랜잭션이 취소돼도 기록은 남는다
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * @return 기록번호(logId). 계약 상세(API-ADM-12)에만 보여 준다
     * @throws BusinessException 저장하지 못하면 503 AUDIT_LOG_FAILED. 부른 쪽은 결과를 주거나 실행하면 안 된다
     */
    public long record(AuditEntry entry) {
        String detail = detailJson(entry);
        if (!lock()) {
            log.error("활동 기록을 저장하지 못함(앞 저장이 끝나지 않음): action={}, operatorId={}", entry.getAction(), entry.getOperatorId());
            throw new BusinessException(AdminErrorCode.AUDIT_LOG_FAILED);
        }
        try {
            return saveWithRetry(entry, detail);
        } catch (DataAccessException | TransactionException e) {
            log.error("활동 기록을 저장하지 못함: action={}, operatorId={}", entry.getAction(), entry.getOperatorId(), e);
            throw new BusinessException(AdminErrorCode.AUDIT_LOG_FAILED);
        } finally {
            writeLock.unlock();
        }
    }

    /** 앞 해시는 유일해서, 다른 서버가 같은 기록 뒤에 먼저 이으면 중복 오류가 난다. 그때는 마지막 기록부터 다시 읽는다. */
    private long saveWithRetry(AuditEntry entry, String detail) {
        for (int attempt = 1; ; attempt++) {
            try {
                return newTransaction.execute(status -> append(entry, detail));
            } catch (DataIntegrityViolationException e) {
                if (!isDuplicate(e) || attempt == MAX_ATTEMPTS) {
                    throw e;
                }
                log.info("다른 활동 기록이 먼저 저장돼 다시 함: attempt={}", attempt);
            }
        }
    }

    /** 유일 제약에 걸린 것만 다시 한다. CHECK나 FK에 걸린 기록은 다시 해도 저장되지 않는다. */
    private static boolean isDuplicate(DataIntegrityViolationException e) {
        return e.getCause() instanceof ConstraintViolationException cause && cause.getKind() == ConstraintKind.UNIQUE;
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

    private boolean lock() {
        try {
            return writeLock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
