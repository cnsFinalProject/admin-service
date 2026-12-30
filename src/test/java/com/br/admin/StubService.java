package com.br.admin;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 시험에서 다른 서비스 자리에 두는 HTTP 서버. 받은 요청을 적어 두고 정한 대로 답한다. */
final class StubService {

    /** 「메서드 주소 본문 서비스토큰 traceId」 */
    final List<String> calls = new CopyOnWriteArrayList<>();
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private volatile HttpHandler answer;
    private HttpServer server;

    StubService() {
        start(0);
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    void answer(HttpHandler handler) {
        answer = handler;
    }

    void answer(int status, String json) {
        answer = exchange -> reply(exchange, status, json);
    }

    /** 연결이 거절되는 동안 할 일을 하고 같은 포트로 다시 연다. */
    void whileDown(ThrowingRunnable work) throws Exception {
        int port = server.getAddress().getPort();
        server.stop(0);
        try {
            work.run();
        } finally {
            start(port);
        }
    }

    void close() {
        server.stop(0);
        threads.shutdownNow();
    }

    static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void start(int port) {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", port), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(threads);
        server.createContext("/", exchange -> {
            calls.add(String.join(" ", exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                exchange.getRequestHeaders().getFirst("X-Service-Token"),
                exchange.getRequestHeaders().getFirst("X-Trace-Id")));
            answer.handle(exchange);
        });
        server.start();
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }
}
