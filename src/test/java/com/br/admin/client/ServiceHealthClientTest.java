package com.br.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.admin.client.ServiceHealthClient.Result;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("상태 주소 부르기")
class ServiceHealthClientTest {

    private final ServiceHealthClient client = new ServiceHealthClient();
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(threads);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        threads.shutdownNow();
    }

    @Test
    void 정상_답이면_걸린_시간을_준다() throws Exception {
        URI url = serve(exchange -> {
            sleep(300);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });

        Result result = check(url);

        assertThat(result.ok()).isTrue();
        assertThat(result.responseMs()).isBetween(290L, 1_900L);
    }

    @ParameterizedTest
    @ValueSource(ints = {204, 302, 404, 500, 503})
    void 답이_200이_아니면_실패다(int status) throws Exception {
        URI url = serve(exchange -> {
            exchange.getResponseHeaders().add("Location", "/elsewhere");
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });

        Result result = check(url);

        assertThat(result.ok()).isFalse();
        assertThat(result.failure()).isEqualTo("HTTP " + status);
        assertThat(result.responseMs()).isNotNull();
    }

    @Test
    void 답이_2초를_넘으면_기다리지_않고_실패다() throws Exception {
        assertTimesOut(serve(exchange -> sleep(10_000)));
    }

    @Test
    void 본문이_끝나지_않아도_2초에_실패다() throws Exception {
        assertTimesOut(serve(exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            sleep(10_000);
        }));
    }

    @Test
    void 연결하지_못하면_실패다() throws Exception {
        URI url = serve(exchange -> exchange.close());
        server.stop(0);

        assertThat(check(url)).isEqualTo(new Result(false, null, "ConnectException"));
    }

    @Test
    void 부른_쪽을_기다리게_하지_않는다() throws Exception {
        URI url = serve(exchange -> sleep(10_000));
        long startedAt = System.nanoTime();

        var call = client.check(url);

        assertThat(call.isDone()).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(1));
        call.get(5, TimeUnit.SECONDS);
    }

    private void assertTimesOut(URI url) throws Exception {
        long startedAt = System.nanoTime();
        assertThat(check(url)).isEqualTo(new Result(false, null, "TimeoutException"));
        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isBetween(Duration.ofMillis(1_900), Duration.ofSeconds(4));
    }

    private Result check(URI url) throws Exception {
        return client.check(url).get(8, TimeUnit.SECONDS);
    }

    private URI serve(HttpHandler handler) {
        server.createContext("/", handler);
        return URI.create("http://localhost:" + server.getAddress().getPort() + "/actuator/health");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
