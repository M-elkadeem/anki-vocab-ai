package com.ankivocab;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Stands in for Anki with AnkiConnect. Like the real one, it does one thing at a time. */
public class FakeAnki {

    /** One note. The deck is stored here, because each note has one card. */
    public record Note(long id, String type, String deck, List<String> fields, List<String> tags) {
    }

    private static final Pattern DECK_QUERY = Pattern.compile("deck:\"(.*?)\" -deck:\".*::\\*\"");

    private final JsonMapper json = new JsonMapper();
    private final HttpServer server;

    public final TreeSet<String> decks = new TreeSet<>();
    public final List<Note> notes = new ArrayList<>();
    public final Map<String, byte[]> media = new TreeMap<>();
    public final List<String> actions = new ArrayList<>();
    public volatile boolean closed;
    /** From this many added notes on, Anki behaves as if it was closed. */
    public volatile int closeAfter;
    /** Runs right before the next note is added. */
    public volatile Runnable beforeNextAdd;

    public FakeAnki() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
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

    public synchronized void reset() {
        decks.clear();
        decks.add("Default");
        notes.clear();
        media.clear();
        actions.clear();
        closed = false;
        closeAfter = Integer.MAX_VALUE;
        beforeNextAdd = null;
    }

    public synchronized Note add(String deck, String type, String... fields) {
        decks.add(deck);
        Note note = new Note(1000 + notes.size(), type, deck, List.of(fields), List.of());
        notes.add(note);
        return note;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (closed) {
                return;
            }
            JsonNode request = json.readTree(exchange.getRequestBody().readAllBytes());
            Runnable hook = beforeNextAdd;
            if (hook != null && request.path("action").asString().equals("addNote")) {
                beforeNextAdd = null;
                hook.run();
            }
            Map<String, Object> answer = new LinkedHashMap<>();
            synchronized (this) {
                if (notes.size() >= closeAfter) {
                    return;
                }
                try {
                    answer.put("result", answer(request.path("action").asString(), request.path("params")));
                    answer.put("error", null);
                } catch (IllegalArgumentException e) {
                    answer.put("result", null);
                    answer.put("error", e.getMessage());
                }
            }
            byte[] body = json.writeValueAsBytes(answer);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private Object answer(String action, JsonNode params) {
        actions.add(action);
        return switch (action) {
            case "deckNames" -> decks;
            case "createDeck" -> decks.add(params.path("deck").asString()) ? 1 : 0;
            case "findNotes" -> find(params.path("query").asString());
            case "notesInfo" -> params.path("notes").valueStream().map(id -> info(id.asLong())).toList();
            case "getDecks" -> Map.of(notes.stream().filter(note -> note.id() == params.path("cards").get(0).asLong() - 1)
                    .findFirst().orElseThrow().deck(), params.path("cards"));
            case "modelFieldNames" -> fieldNames(params.path("modelName").asString());
            case "storeMediaFile" -> store(params.path("filename").asString(), params.path("data").asString());
            case "addNote" -> addNote(params.path("note"));
            default -> throw new IllegalArgumentException("unsupported action");
        };
    }

    private List<Long> find(String query) {
        Matcher matcher = DECK_QUERY.matcher(query);
        String deck = matcher.matches() ? matcher.group(1).replaceAll("\\\\(.)", "$1") : null;
        return notes.stream().filter(note -> deck == null || note.deck().equals(deck)).map(Note::id).toList();
    }

    private Map<String, Object> info(long id) {
        return notes.stream().filter(note -> note.id() == id).findFirst().<Map<String, Object>>map(note -> {
            Map<String, Object> fields = new LinkedHashMap<>();
            // In the wrong order on purpose, because only "order" counts.
            for (int i = note.fields().size() - 1; i >= 0; i--) {
                fields.put("Field" + i, Map.of("value", note.fields().get(i), "order", i));
            }
            return Map.of("noteId", id, "modelName", note.type(), "fields", fields, "cards", List.of(id + 1));
        }).orElse(Map.of());
    }

    private static List<String> fieldNames(String model) {
        if (!model.equals("Basic")) {
            throw new IllegalArgumentException("model was not found: " + model);
        }
        return List.of("Front", "Back");
    }

    private String store(String name, String base64) {
        media.put(name, Base64.getDecoder().decode(base64));
        return name;
    }

    private long addNote(JsonNode note) {
        String deck = note.path("deckName").asString();
        String front = note.path("fields").path("Front").asString();
        if (!decks.contains(deck)) {
            throw new IllegalArgumentException("deck was not found: " + deck);
        }
        if (notes.stream().anyMatch(other -> other.fields().getFirst().equals(front))) {
            throw new IllegalArgumentException("cannot create note because it is a duplicate");
        }
        Note added = new Note(1000 + notes.size(), note.path("modelName").asString(), deck,
                List.of(front, note.path("fields").path("Back").asString()),
                note.path("tags").valueStream().map(JsonNode::asString).toList());
        notes.add(added);
        return added.id();
    }
}
