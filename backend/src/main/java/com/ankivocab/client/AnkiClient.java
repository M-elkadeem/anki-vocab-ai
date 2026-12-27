package com.ankivocab.client;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.StreamSupport;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Talks to Anki through the add-on AnkiConnect. On purpose, this class can only read and add. It has no
 * method that changes or deletes something that is already in Anki.
 */
@Component
@EnableConfigurationProperties(AnkiProperties.class)
public class AnkiClient {

    private static final int API_VERSION = 6;
    private static final int NOTES_PER_REQUEST = 1000;
    private static final String TAG = "anki-vocab-ai";

    private final RestClient http;
    private final JsonMapper json;
    private final String noteType;
    private final boolean enabled;
    private final CircuitBreaker circuit;

    public AnkiClient(AnkiProperties properties, JsonMapper json, Circuits circuits) {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(properties.readTimeout());
        this.http = RestClient.builder().baseUrl(properties.url()).requestFactory(factory).build();
        this.json = json;
        this.noteType = properties.noteType();
        this.enabled = properties.enabled();
        this.circuit = circuits.anki();
    }

    /** False on a server that is not the computer with Anki. */
    public boolean isEnabled() {
        return enabled;
    }

    public List<String> deckNames() {
        return strings(call("deckNames", Map.of()));
    }

    public void createDeck(String name) {
        call("createDeck", Map.of("deck", name));
    }

    public List<AnkiNote> allNotes() {
        return findNotes("deck:*");
    }

    /** The notes of one deck, without the ones in its subdecks. */
    public List<AnkiNote> notesInDeck(String deck) {
        // In a search, these characters have a special meaning.
        String name = deck.replaceAll("([\\\\\"*_])", "\\\\$1");
        return findNotes("deck:\"" + name + "\" -deck:\"" + name + "::*\"");
    }

    /** The deck of a note. If its cards are in several decks, this is the first one. */
    public Optional<String> deckOf(AnkiNote note) {
        if (note.cardIds().isEmpty()) {
            return Optional.empty();
        }
        return call("getDecks", Map.of("cards", note.cardIds())).propertyNames().stream()
                .min(Comparator.naturalOrder());
    }

    /** Saves a sound in Anki and returns the name of the file. */
    public String storeSound(String fileName, byte[] mp3) {
        // Jackson writes a byte array as Base64, which is what AnkiConnect expects.
        return call("storeMediaFile", Map.of("filename", fileName, "data", mp3)).asString();
    }

    /** Adds a note and returns its id. Empty if Anki already has a note with exactly this front. */
    public Optional<Long> addNote(String deck, String front, String back) {
        // The field names depend on the language of Anki, so they are not written down here.
        List<String> names = strings(call("modelFieldNames", Map.of("modelName", noteType)));
        if (names.size() < 2) {
            throw AnkiException.refused("the note type \"" + noteType + "\" needs two fields");
        }
        Map<String, Object> note = Map.of(
                "deckName", deck,
                "modelName", noteType,
                "fields", Map.of(names.get(0), front, names.get(1), back),
                "tags", List.of(TAG),
                "options", Map.of("allowDuplicate", false));
        try {
            return Optional.of(call("addNote", Map.of("note", note)).asLong());
        } catch (AnkiException e) {
            if (e.getMessage().contains("duplicate")) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private List<AnkiNote> findNotes(String query) {
        List<Long> ids = StreamSupport.stream(call("findNotes", Map.of("query", query)).spliterator(), false)
                .map(JsonNode::asLong)
                .toList();
        List<AnkiNote> notes = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += NOTES_PER_REQUEST) {
            List<Long> part = ids.subList(from, Math.min(ids.size(), from + NOTES_PER_REQUEST));
            for (JsonNode note : call("notesInfo", Map.of("notes", part))) {
                // A note that was deleted a moment ago comes back as an empty object.
                if (note.has("noteId")) {
                    notes.add(toNote(note));
                }
            }
        }
        return notes;
    }

    private static AnkiNote toNote(JsonNode note) {
        List<String> fields = note.path("fields").valueStream()
                .sorted(Comparator.comparingInt(field -> field.path("order").asInt()))
                .map(field -> field.path("value").asString())
                .toList();
        List<Long> cards = note.path("cards").valueStream().map(JsonNode::asLong).toList();
        return new AnkiNote(note.path("noteId").asLong(), note.path("modelName").asString(), fields, cards);
    }

    private static List<String> strings(JsonNode list) {
        return list.valueStream().map(JsonNode::asString).toList();
    }

    private JsonNode call(String action, Map<String, Object> params) {
        if (!enabled) {
            throw AnkiException.notConnected();
        }
        try {
            return circuit.executeSupplier(() -> send(action, params));
        } catch (CallNotPermittedException e) {
            throw AnkiException.paused();
        }
    }

    private JsonNode send(String action, Map<String, Object> params) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", action);
        body.put("version", API_VERSION);
        body.put("params", params);
        JsonNode answer;
        try {
            byte[] bytes = http.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsBytes(body))
                    .retrieve()
                    .body(byte[].class);
            answer = json.readTree(bytes == null ? new byte[0] : bytes);
        } catch (RestClientException | JacksonException e) {
            throw AnkiException.unreachable(e);
        }
        if (!answer.has("result") || !answer.has("error")) {
            throw AnkiException.refused("something that is not from AnkiConnect");
        }
        if (!answer.get("error").isNull()) {
            throw AnkiException.refused(answer.get("error").asString());
        }
        return answer.get("result");
    }
}
