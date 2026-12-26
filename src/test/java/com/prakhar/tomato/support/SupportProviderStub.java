package com.prakhar.tomato.support;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

// A real local HTTP provider simulation. Tests never contact Groq or use a real API key.
public final class SupportProviderStub implements AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public final AtomicInteger calls = new AtomicInteger();
    public final List<String> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;
    private final java.util.concurrent.ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    public volatile int status = 200;
    public volatile String response = tool("get_order_status", "{}");
    public volatile long delayMillis;
    public volatile Runnable onRequest = () -> {
    };
    public volatile String authorization;

    public SupportProviderStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                onRequest.run();
                if (delayMillis > 0) Thread.sleep(delayMillis);
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (IOException disconnected) {
                // Expected when a timeout test closes its request.
            }
        });
        server.start();
    }

    public static String tool(String name, String arguments) {
        return JSON.writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", "tool_calls", "message",
                Map.of("role", "assistant", "content", "Untrusted model text claiming the order is DELIVERED.",
                        "tool_calls", List.of(Map.of("id", "call_fixture_1", "type", "function", "function",
                                Map.of("name", name, "arguments", arguments))))))));
    }

    public URI endpoint() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/chat/completions");
    }

    public void reset() {
        calls.set(0);
        requests.clear();
        status = 200;
        response = tool("get_order_status", "{}");
        delayMillis = 0;
        onRequest = () -> {
        };
        authorization = null;
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
