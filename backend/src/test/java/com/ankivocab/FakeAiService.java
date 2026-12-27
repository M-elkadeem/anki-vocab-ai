package com.ankivocab;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Stands in for the Python service, with real HTTP but without a real AI. */
public class FakeAiService {

    /** One request that arrived. */
    public record Call(String path, String body) {
        public String read(String field) {
            return JsonPath.read(body, "$." + field);
        }
    }

    private static final String DOWN = """
            {"status": 503, "detail": "The AI provider cannot be reached", "code": "ai_unavailable"}""";

    public final List<Call> calls = new CopyOnWriteArrayList<>();
    public final AtomicInteger mostAtOnce = new AtomicInteger();
    public volatile boolean aiDown;
    public volatile boolean audioDown;
    public volatile boolean noVoice;
    public volatile boolean refuse;
    public volatile long delayMillis;
    /** Runs while the AI "thinks" about a revision. */
    public volatile Runnable duringRevision;

    private final AtomicInteger open = new AtomicInteger();
    private final HttpServer server;

    public FakeAiService() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void reset() {
        calls.clear();
        mostAtOnce.set(0);
        aiDown = false;
        audioDown = false;
        noVoice = false;
        refuse = false;
        delayMillis = 0;
        duringRevision = null;
    }

    public List<Call> calls(String path) {
        return calls.stream().filter(call -> call.path().equals(path)).toList();
    }

    private void handle(HttpExchange exchange) throws IOException {
        mostAtOnce.accumulateAndGet(open.incrementAndGet(), Math::max);
        try (exchange) {
            Call call = new Call(exchange.getRequestURI().getPath(),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            calls.add(call);
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
            switch (call.path()) {
                case "/generate" -> generate(exchange, call.read("word"));
                case "/revise" -> revise(exchange, call.read("request"));
                case "/audio" -> audio(exchange, call.read("text"));
                default -> answer(exchange, 404, "text/plain", "?".getBytes(StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            open.decrementAndGet();
        }
    }

    private void generate(HttpExchange exchange, String word) throws IOException {
        if (aiDown) {
            json(exchange, 503, DOWN);
        } else if (refuse) {
            json(exchange, 422, """
                    {"detail": "The AI refused this word", "code": "ai_refused", "retryable": false}""");
        } else if (word.equals("Huas")) {
            json(exchange, 200, "{\"knownWord\": false, \"suggestion\": \"Haus\"}");
        } else if (word.equals("xqzt")) {
            json(exchange, 200, "{\"knownWord\": false, \"suggestion\": null}");
        } else {
            json(exchange, 200, """
                    {"knownWord": true, "suggestion": null, "meaning": "meaning of %1$s",
                     "exampleSentence": "Satz mit %1$s.", "wordType": "noun", "notes": "das %1$s",
                     "spokenWord": "das %1$s"}""".formatted(word));
        }
    }

    private void revise(HttpExchange exchange, String request) throws IOException {
        if (duringRevision != null) {
            duringRevision.run();
        }
        if (aiDown) {
            json(exchange, 503, DOWN);
        } else if ("Who won the match?".equals(request)) {
            json(exchange, 200, "{\"fitsCard\": false}");
        } else {
            json(exchange, 200, """
                    {"fitsCard": true, "meaning": "new meaning", "exampleSentence": "Neuer Satz: %s.",
                     "wordType": "noun", "notes": null}""".formatted(request));
        }
    }

    private void audio(HttpExchange exchange, String text) throws IOException {
        if (noVoice) {
            json(exchange, 422, """
                    {"detail": "There is no voice for this language", "code": "audio_language_not_supported"}""");
        } else if (audioDown) {
            json(exchange, 503, "{\"detail\": \"No voice service\", \"code\": \"audio_unavailable\"}");
        } else {
            answer(exchange, 200, "audio/mpeg", ("mp3 of " + text).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        answer(exchange, status, status == 200 ? "application/json" : "application/problem+json",
                body.getBytes(StandardCharsets.UTF_8));
    }

    private static void answer(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }
}
