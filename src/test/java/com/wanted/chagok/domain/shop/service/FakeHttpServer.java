package com.wanted.chagok.domain.shop.service;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 외부 공공데이터 API 대신 쓰는 로컬 HTTP 서버(시험 전용). CI는 실제 외부 API를 부르지 않는다(chagok-docs#317 02-2 「0. 공통」).
 * 받은 요청의 원래 쿼리 문자열·본문을 기록해 인코딩·전송 값을 확인한다.
 */
final class FakeHttpServer implements AutoCloseable {

    private final HttpServer server;
    private final AtomicReference<String> rawQuery = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private final Map<String, String> extraHeaders = new ConcurrentHashMap<>();

    private volatile int status = 200;
    private volatile String contentType = "application/json;charset=UTF-8";
    private volatile byte[] body = new byte[0];
    private volatile long delayMs;

    FakeHttpServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            method.set(exchange.getRequestMethod());
            rawQuery.set(exchange.getRequestURI().getRawQuery());
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.getResponseHeaders().set("Content-Type", contentType);
            extraHeaders.forEach((name, value) -> exchange.getResponseHeaders().set(name, value));
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    FakeHttpServer respond(int status, String json) {
        this.status = status;
        this.body = json.getBytes(StandardCharsets.UTF_8);
        return this;
    }

    /** 모든 응답에 붙일 헤더(리다이렉트 시험의 Location 등) */
    FakeHttpServer header(String name, String value) {
        extraHeaders.put(name, value);
        return this;
    }

    /** 본문 바이트를 그대로(크기 상한 시험) */
    FakeHttpServer respondBytes(int status, byte[] bytes) {
        this.status = status;
        this.body = bytes;
        return this;
    }

    FakeHttpServer contentType(String contentType) {
        this.contentType = contentType;
        return this;
    }

    FakeHttpServer delay(long delayMs) {
        this.delayMs = delayMs;
        return this;
    }

    String rawQuery() {
        return rawQuery.get();
    }

    String requestBody() {
        return requestBody.get();
    }

    String method() {
        return method.get();
    }

    int calls() {
        return calls.get();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
