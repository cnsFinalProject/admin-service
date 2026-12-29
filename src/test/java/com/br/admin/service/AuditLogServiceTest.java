package com.br.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.br.admin.entity.AuditLog;
import com.br.admin.repository.AuditLogRepository;
import com.br.common.error.BusinessException;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("활동 기록을 저장하지 못할 때")
class AuditLogServiceTest {

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AuditLogService service =
        new AuditLogService(repository, transactions, JsonMapper.builder().build(), Clock.systemUTC());

    @Test
    void 다른_서버가_먼저_저장하면_마지막_기록을_다시_읽어_저장한다() {
        AuditLog saved = mock(AuditLog.class);
        when(saved.getId()).thenReturn(12L);
        AuditLog savedByOther = mock(AuditLog.class);
        when(savedByOther.getHash()).thenReturn("a".repeat(64));
        when(repository.findFirstByOrderByIdDesc()).thenReturn(Optional.empty(), Optional.of(savedByOther));
        DataIntegrityViolationException duplicate = violation(ConstraintKind.UNIQUE);
        when(repository.save(any())).thenThrow(duplicate).thenReturn(saved);

        assertThat(service.record(AuditEntry.memberSearch(7L, true))).isEqualTo(12L);
        ArgumentCaptor<AuditLog> tried = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository, times(2)).save(tried.capture());
        assertThat(tried.getAllValues()).extracting(AuditLog::getPreviousHash)
            .containsExactly(AuditLog.FIRST_PREVIOUS_HASH, "a".repeat(64));
    }

    @Test
    void 정한_횟수만큼_해도_안_되면_503_AUDIT_LOG_FAILED다() {
        when(repository.findFirstByOrderByIdDesc()).thenReturn(Optional.empty());
        DataIntegrityViolationException duplicate = violation(ConstraintKind.UNIQUE);
        when(repository.save(any())).thenThrow(duplicate);

        assertAuditLogFailed();
        verify(repository, times(AuditLogService.MAX_ATTEMPTS)).save(any());
    }

    @Test
    void 교착으로_취소되면_같은_횟수_안에서_다시_한다() {
        when(repository.findFirstByOrderByIdDesc()).thenReturn(Optional.empty());
        when(repository.save(any())).thenThrow(new CannotAcquireLockException("deadlock"));

        assertAuditLogFailed();
        verify(repository, times(AuditLogService.MAX_ATTEMPTS)).save(any());
    }

    @Test
    void 오래_기다리다_실패하면_횟수가_남아도_그만한다() {
        when(repository.findFirstByOrderByIdDesc()).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(call -> {
            Thread.sleep(AuditLogService.RETRY_LIMIT);
            throw new CannotAcquireLockException("lock wait timeout");
        });

        assertAuditLogFailed();
        verify(repository, times(1)).save(any());
    }

    @Test
    void DB_규칙에_걸린_기록은_다시_해_보지_않고_거절한다() {
        when(repository.findFirstByOrderByIdDesc()).thenReturn(Optional.empty());
        DataIntegrityViolationException check = violation(ConstraintKind.CHECK);
        when(repository.save(any())).thenThrow(check);

        assertAuditLogFailed();
        verify(repository, times(1)).save(any());
    }

    @Test
    void DB에_연결하지_못하면_503_AUDIT_LOG_FAILED이고_연결되면_다음_저장은_된다() throws Exception {
        AuditLog saved = mock(AuditLog.class);
        when(saved.getId()).thenReturn(12L);
        when(repository.findFirstByOrderByIdDesc()).thenReturn(Optional.empty());
        when(repository.save(any())).thenReturn(saved);
        when(transactions.getTransaction(any()))
            .thenThrow(new CannotCreateTransactionException("down"))
            .thenReturn(mock(TransactionStatus.class));

        assertAuditLogFailed();
        verify(repository, never()).save(any());
        // 앞 저장이 잠금을 풀지 않았으면 다른 스레드의 저장은 실패한다
        assertThat(CompletableFuture.supplyAsync(() -> service.record(AuditEntry.memberSearch(7L, true)))
            .get(10, TimeUnit.SECONDS)).isEqualTo(12L);
    }

    /** 실제 DB에서 Spring이 던지는 모양과 같다(AuditLogIntegrationTest의 동시 저장에서 확인) */
    private static DataIntegrityViolationException violation(ConstraintKind kind) {
        ConstraintViolationException cause = mock(ConstraintViolationException.class);
        when(cause.getKind()).thenReturn(kind);
        return new DataIntegrityViolationException("violation", cause);
    }

    private void assertAuditLogFailed() {
        assertThatThrownBy(() -> service.record(AuditEntry.memberSearch(7L, true)))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.AUDIT_LOG_FAILED);
                assertThat(e.getErrorCode().status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            });
    }
}
