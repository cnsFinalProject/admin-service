package com.br.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.br.admin.client.TradeReturnRetryClient;
import com.br.common.error.BusinessException;
import feign.Request;
import feign.Request.HttpMethod;
import feign.RetryableException;
import feign.codec.EncodeException;
import java.io.IOException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

@DisplayName("재반환에서 trade의 답을 받지 못할 때")
class ReturnRetryServiceTest {

    private final TradeReturnRetryClient trade = mock(TradeReturnRetryClient.class);
    private final AuditLogService auditLog = mock(AuditLogService.class);
    private final ReturnRetryService service = new ReturnRetryService(trade, auditLog);

    static Stream<Arguments> failures() {
        return Stream.of(
            Arguments.of(new SocketTimeoutException("Connect timed out"), "CONNECT_FAILED", "NOT_ACCEPTED"),
            Arguments.of(new UnknownHostException("trade-service"), "CONNECT_FAILED", "NOT_ACCEPTED"),
            Arguments.of(new NoRouteToHostException("No route to host"), "CONNECT_FAILED", "NOT_ACCEPTED"),
            Arguments.of(new SocketTimeoutException("Read timed out"), "TIMEOUT", "UNKNOWN"),
            Arguments.of(new SocketTimeoutException(), "TIMEOUT", "UNKNOWN"),
            Arguments.of(new IOException("Unexpected end of file"), "TIMEOUT", "UNKNOWN"));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void 연결되지_않은_것만_접수되지_않음이고_보낸_뒤의_실패는_모름이다(IOException failure, String cause, String result) {
        Request request = Request.create(HttpMethod.POST, "/", Map.of(), null, null, null);
        when(trade.retryReturn(anyLong(), any()))
            .thenThrow(new RetryableException(-1, "실패", HttpMethod.POST, failure, (Long) null, request));

        assertThatThrownBy(() -> service.retry(7L, 51L, "이유", System.nanoTime()))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.getErrorCode().name()).isEqualTo("UPSTREAM_UNAVAILABLE");
                assertThat(e.getDetails()).isEqualTo(Map.of("result", result));
            });
        ArgumentCaptor<AuditEntry> recorded = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditLog, times(2)).recordBefore(recorded.capture(), anyLong());
        assertThat(recorded.getAllValues().getLast().getDetail()).isEqualTo(Map.of("cause", cause));
        verify(trade, times(1)).retryReturn(anyLong(), any());
    }

    @Test
    void 요청을_만들다_실패하면_보내지_않은_것이라_접수되지_않음이다() {
        when(trade.retryReturn(anyLong(), any())).thenThrow(new EncodeException("실패"));

        assertThatThrownBy(() -> service.retry(7L, 51L, "이유", System.nanoTime()))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getDetails()).isEqualTo(Map.of("result", "NOT_ACCEPTED")));
        ArgumentCaptor<AuditEntry> recorded = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditLog, times(2)).recordBefore(recorded.capture(), anyLong());
        assertThat(recorded.getAllValues().getLast().getDetail()).isEqualTo(Map.of("cause", "CONNECT_FAILED"));
    }

    @Test
    void 요청_기록이_너무_늦게_끝나면_trade를_부르지_않는다() {
        long receivedAt = System.nanoTime() - ReturnRetryService.CALL_TRADE_WITHIN.toNanos();

        assertThatThrownBy(() -> service.retry(7L, 51L, "이유", receivedAt))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.AUDIT_LOG_FAILED));
        verifyNoInteractions(trade);
    }
}
