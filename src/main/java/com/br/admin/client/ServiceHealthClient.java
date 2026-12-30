package com.br.admin.client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * 서비스의 상태 주소를 부른다. 내부 API가 아니라서 서비스 토큰과 운영자 정보를 싣지 않게 Feign을 쓰지 않는다.
 * 부른 쪽을 기다리게 하지 않아, 한 곳이 늦어도 다른 곳의 확인이 밀리지 않는다.
 */
@Component
public class ServiceHealthClient {

    /** 이 시간을 넘으면 응답 없음이다(코드 정의 ServiceStatus). */
    static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    /**
     * @param ok         2초 안에 200으로 답했는지
     * @param responseMs 답을 받은 시간(밀리초). 답이 없으면 null
     * @param failure    로그에 남길 실패 까닭. 200으로 답했으면 null
     */
    public record Result(boolean ok, Long responseMs, String failure) {
    }

    /** 실패해도 예외로 끝나지 않고 {@code ok = false}로 끝난다. */
    public CompletableFuture<Result> check(URI url) {
        long startedAt = System.nanoTime();
        CompletableFuture<HttpResponse<Void>> call =
            http.sendAsync(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.discarding());
        // 요청의 제한 시간은 본문을 받는 동안을 재지 않아, 이름 찾기부터 본문 끝까지를 한 번에 잰다
        return call.copy()
            .orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
            .handle((response, error) -> {
                if (error != null) {
                    call.cancel(true);
                    Throwable cause = error instanceof CompletionException ? error.getCause() : error;
                    return new Result(false, null, cause.getClass().getSimpleName());
                }
                long responseMs = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
                int code = response.statusCode();
                return code == 200 ? new Result(true, responseMs, null) : new Result(false, responseMs, "HTTP " + code);
            });
    }
}
