package com.br.admin.service;

import com.br.common.client.InternalApiException;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 관리자 조회의 순서를 지킨다: 맡은 서비스에서 조회 → 활동 기록 저장 → 결과(F-ADM-07).
 * 맡은 서비스가 답하지 않으면 예외가 그대로 나가 기록이 남지 않고, 기록하지 못하면 결과를 주지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AuditedLookup {

    private final AuditLogService auditLogService;

    /** 목록. 0건도 결과라서 남긴다. */
    public <T> T search(Supplier<T> lookup, Function<T, AuditEntry> entry) {
        T result = answerOf(lookup);
        auditLogService.record(entry.apply(result));
        return result;
    }

    /**
     * 상세. 맡은 서비스가 없는 대상이라고 답한 것도 남긴 뒤 그 404를 그대로 준다.
     *
     * @param notFoundCode 맡은 서비스가 없는 대상일 때 주는 오류 코드. 다른 오류는 남기지 않는다
     */
    public <T> T view(Supplier<T> lookup, Function<T, AuditEntry> found, String notFoundCode, AuditEntry notFound) {
        T result;
        try {
            result = answerOf(lookup);
        } catch (InternalApiException e) {
            if (e.is(notFoundCode)) {
                auditLogService.record(notFound);
            }
            throw e;
        }
        auditLogService.record(found.apply(result));
        return result;
    }

    /** Feign은 빈 답(204, 빈 본문, null)을 null로 준다. 찾은 것으로 기록하지 않고 500으로 끝낸다. */
    private static <T> T answerOf(Supplier<T> lookup) {
        return Objects.requireNonNull(lookup.get(), "맡은 서비스가 빈 답을 줌");
    }
}
