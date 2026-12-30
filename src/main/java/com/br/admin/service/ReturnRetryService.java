package com.br.admin.service;

import com.br.admin.client.TradeReturnRetryClient;
import com.br.admin.dto.ReturnRetryResponse;
import com.br.admin.dto.TransferReturnRetryRequest;
import com.br.admin.service.AuditEntry.ReturnRetryCause;
import com.br.common.error.BusinessException;
import com.br.common.error.CommonErrorCode;
import feign.FeignException;
import feign.Response;
import feign.codec.EncodeException;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * API-ADM-13 재반환(F-ADM-06, F-TR-22). 요청 기록 저장 → trade 호출 → 결과를 새 줄로 저장(F-ADM-07).
 * 누른 기록을 먼저 저장하고(P1), 답을 못 받으면 실패가 아니라 모름으로 답하며 다시 부르지 않는다(P2).
 *
 * <p>gateway가 10초에 끊으므로 단계마다 시작할 수 있는 때를 정한다. 모두 로그인 확인을 시작한 때부터 센다.
 * 1.5초까지 요청 기록 → 2.5초까지 trade 호출(연결 1초, 응답 2초) → 6초까지 결과 기록(DB 연결 대기 3초).
 * trade와 DB가 정한 시간 안에 답하거나 끊기면 모두 겹쳐도 9초쯤에 답한다.
 *
 * <p>막지 못하는 경우: 응답 2초는 한 번 읽을 때의 제한이라, trade가 헤더나 8KB 이하의 길이를 알린 본문을
 * 조금씩 나눠 보내면 그보다 길어진다. 그 밖의 본문은 읽기와 읽기 사이에 1초가 지났는지 봐, 마지막 읽기까지 3초쯤 걸릴 수 있다.
 * 주소(DNS)를 찾는 시간과 DB 연결이 살아 있는지 확인하는 시간(1초까지)은 위 계산에 없다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReturnRetryService {

    static final Duration RECORD_REQUEST_WITHIN = Duration.ofMillis(1500);
    /** 요청 기록의 저장(1초)까지 합친 시간. 넘으면 운영자가 이미 시간 초과를 봤을 수 있어 돈을 움직이지 않는다. */
    static final Duration CALL_TRADE_WITHIN = Duration.ofMillis(2500);
    static final Duration RECORD_RESULT_WITHIN = Duration.ofSeconds(6);
    private static final Duration READ_BODY_WITHIN = Duration.ofSeconds(1);

    private final TradeReturnRetryClient tradeReturnRetryClient;
    private final AuditLogService auditLogService;

    /** @param receivedAt 로그인 확인을 시작한 때(System.nanoTime) */
    public ReturnRetryResponse retry(long operatorId, long transferId, String reason, long receivedAt) {
        auditLogService.recordBefore(
            AuditEntry.returnRetryRequested(operatorId, transferId, reason), receivedAt + RECORD_REQUEST_WITHIN.toNanos());
        if (System.nanoTime() - receivedAt > CALL_TRADE_WITHIN.toNanos()) {
            log.error("재반환 요청 기록이 늦게 저장돼 trade를 부르지 않음: transferId={}, operatorId={}", transferId, operatorId);
            throw new BusinessException(AdminErrorCode.AUDIT_LOG_FAILED);
        }

        Optional<ReturnRetryCause> notAccepted = callTrade(operatorId, transferId);
        recordResult(
            notAccepted.map(cause -> AuditEntry.returnRetryNotAccepted(operatorId, transferId, cause))
                .orElseGet(() -> AuditEntry.returnRetryAccepted(operatorId, transferId)),
            receivedAt + RECORD_RESULT_WITHIN.toNanos());
        if (notAccepted.isPresent()) {
            throw toException(notAccepted.get());
        }
        return new ReturnRetryResponse(ReturnRetryResponse.Status.ACCEPTED);
    }

    /** @return 접수됐으면 비어 있고, 아니면 접수되지 않았거나 접수됐는지 모르는 원인 */
    private Optional<ReturnRetryCause> callTrade(long operatorId, long transferId) {
        try (Response response = tradeReturnRetryClient.retryReturn(transferId, new TransferReturnRetryRequest(operatorId))) {
            log.info("재반환 trade 응답: transferId={}, status={}", transferId, response.status());
            readToEnd(response);
            return switch (response.status()) {
                case 202 -> Optional.empty();
                case 409 -> Optional.of(ReturnRetryCause.INVALID_STATE);
                case 503 -> Optional.of(ReturnRetryCause.TRADE_503);
                // TODO(결정필요): 명세는 500까지만 정했다. 401처럼 정하지 않은 답도 접수됐다고도 안 됐다고도 하지 않는다
                default -> Optional.of(ReturnRetryCause.TRADE_500);
            };
        } catch (EncodeException e) {
            // 요청을 만들다 실패해 trade에 연결하지도 않았다. 이 서비스의 버그라 스택까지 남긴다
            log.error("재반환 요청을 만들지 못함: transferId={}", transferId, e);
            return Optional.of(ReturnRetryCause.CONNECT_FAILED);
        } catch (FeignException e) {
            // 답을 다 받지 못했다. 상태 코드만 받고 본문에서 멈춘 것(RetryableException이 아님)도 여기로 온다
            ReturnRetryCause cause = isNotConnected(e.getCause()) ? ReturnRetryCause.CONNECT_FAILED : ReturnRetryCause.TIMEOUT;
            // 예외 문구에는 호출 주소가 들어 있어 종류만 남긴다
            log.warn("재반환 trade 호출 실패: transferId={}, cause={}, status={}, {}", transferId, cause, e.status(),
                e.getCause() == null ? null : e.getCause().getClass().getSimpleName());
            return Optional.of(cause);
        } catch (IOException e) {
            log.warn("재반환 trade 응답의 본문을 끝까지 받지 못함: transferId={}, {}", transferId, e.getClass().getSimpleName());
            return Optional.of(ReturnRetryCause.TIMEOUT);
        }
    }

    /** Feign은 길이를 알고 8KB 이하인 본문만 미리 읽는다. 나머지도 끝까지 와야 답을 받은 것으로 본다. 내용은 쓰지 않는다. */
    private static void readToEnd(Response response) throws IOException {
        if (response.body() == null) {
            return;
        }
        long startedAt = System.nanoTime();
        InputStream body = response.body().asInputStream();
        byte[] buffer = new byte[1024];
        while (body.read(buffer) >= 0) {
            if (System.nanoTime() - startedAt > READ_BODY_WITHIN.toNanos()) {
                throw new SocketTimeoutException("본문이 정한 시간 안에 끝나지 않음");
            }
        }
    }

    /** 연결 시간 초과와 응답 시간 초과는 예외 종류가 같아 문구로 나눈다. 문구를 모르면 접수됐는지 모르는 것으로 본다. */
    private static boolean isNotConnected(Throwable cause) {
        return cause instanceof ConnectException
            || cause instanceof NoRouteToHostException
            || cause instanceof UnknownHostException
            || cause instanceof SocketTimeoutException && String.valueOf(cause.getMessage()).contains("onnect timed out");
    }

    /** trade의 답은 이미 정해졌으므로 결과 줄을 저장하지 못해도 그 답을 그대로 준다. */
    private void recordResult(AuditEntry entry, long deadline) {
        try {
            auditLogService.recordBefore(entry, deadline);
        } catch (RuntimeException e) {
            log.error("재반환 결과를 활동 기록에 남기지 못함: action={}, transferId={}, operatorId={}, detail={}",
                entry.getAction(), entry.getTargetId(), entry.getOperatorId(), entry.getDetail());
        }
    }

    private static BusinessException toException(ReturnRetryCause cause) {
        return switch (cause) {
            case INVALID_STATE -> new BusinessException(CommonErrorCode.INVALID_STATE);
            case TRADE_503, CONNECT_FAILED ->
                new BusinessException(CommonErrorCode.UPSTREAM_UNAVAILABLE, Map.of("result", "NOT_ACCEPTED"));
            case TIMEOUT, TRADE_500 ->
                new BusinessException(CommonErrorCode.UPSTREAM_UNAVAILABLE, Map.of("result", "UNKNOWN"));
        };
    }
}
