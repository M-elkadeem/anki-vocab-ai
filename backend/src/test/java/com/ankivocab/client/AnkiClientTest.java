package com.ankivocab.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.util.List;
import java.util.stream.LongStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.json.JsonMapper;

/** Exactly what is sent to AnkiConnect, and what happens with its good and bad answers. */
class AnkiClientTest {

    @RegisterExtension
    static final WireMockExtension ANKI = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig().dynamicPort()).build();

    private Circuits circuits;
    private AnkiClient client;

    @BeforeEach
    void newClient() {
        client = client(true);
    }

    private AnkiClient client(boolean enabled) {
        circuits = new Circuits(new ResilienceProperties(4, Duration.ofMinutes(1), Duration.ofMinutes(1), 1000));
        return new AnkiClient(new AnkiProperties(enabled, ANKI.baseUrl(), "Basic", Duration.ofMillis(300),
                Duration.ofMillis(300)), JsonMapper.builder().build(), circuits);
    }

    // ---------- requests ----------

    @Test
    void readsAndCreatesDecks() {
        answer("deckNames", "[\"Default\", \"Lektion 7\"]");
        answer("createDeck", "5");

        assertThat(client.deckNames()).containsExactly("Default", "Lektion 7");
        client.createDeck("Test");
        verifySent("{\"action\": \"createDeck\", \"version\": 6, \"params\": {\"deck\": \"Test\"}}");
    }

    @Test
    void readsNotesInTheOrderOfTheirFields() {
        answer("findNotes", "[1, 2]");
        answer("notesInfo", """
                [{"noteId": 1, "modelName": "Basic", "cards": [11, 12], "fields": {
                    "Back": {"value": "house", "order": 1}, "Front": {"value": "Haus", "order": 0}}}, {}]""");

        assertThat(client.allNotes()).containsExactly(new AnkiNote(1, "Basic", List.of("Haus", "house"), List.of(11L, 12L)));
        verifySent("{\"action\": \"findNotes\", \"version\": 6, \"params\": {\"query\": \"deck:*\"}}");
        verifySent("{\"action\": \"notesInfo\", \"version\": 6, \"params\": {\"notes\": [1, 2]}}");
    }

    @Test
    void manyNotesAreReadInParts() {
        answer("notesInfo", "[]");
        assertThat(partsFor(2001)).containsExactly(1000, 1000, 1);
        assertThat(partsFor(1000)).containsExactly(1000);
        assertThat(partsFor(0)).isEmpty();
    }

    private List<Integer> partsFor(int notes) {
        ANKI.resetRequests();
        answer("findNotes", LongStream.rangeClosed(1, notes).boxed().toList().toString());
        client.allNotes();
        return ANKI.findAll(postRequestedFor(anyUrl()).withRequestBody(action("notesInfo"))).stream()
                .map(request -> JsonMapper.builder().build().readTree(request.getBody()).at("/params/notes").size())
                .toList();
    }

    @Test
    void specialCharactersInADeckNameAreNotASearch() {
        answer("findNotes", "[1]");
        answer("notesInfo", "[{\"noteId\": 1, \"modelName\": \"Basic\", \"cards\": [], \"fields\": {}}]");
        assertThat(client.notesInDeck("a_b*\"c\\d")).containsExactly(new AnkiNote(1, "Basic", List.of(), List.of()));
        verifySent("""
                {"action": "findNotes", "version": 6,
                 "params": {"query": "deck:\\"a\\\\_b\\\\*\\\\\\"c\\\\\\\\d\\" -deck:\\"a\\\\_b\\\\*\\\\\\"c\\\\\\\\d::*\\""}}""");
    }

    @Test
    void findsTheDeckOfANote() {
        answer("getDecks", "{\"Z\": [11], \"A\": [12]}");
        assertThat(client.deckOf(new AnkiNote(1, "Basic", List.of(), List.of(11L, 12L)))).contains("A");
        verifySent("{\"action\": \"getDecks\", \"version\": 6, \"params\": {\"cards\": [11, 12]}}");
        assertThat(client.deckOf(new AnkiNote(1, "Basic", List.of(), List.of()))).isEmpty();
    }

    @Test
    void addsASoundAndANote() {
        answer("storeMediaFile", "\"a.mp3\"");
        // Anki in German has German names for the fields.
        answer("modelFieldNames", "[\"Vorderseite\", \"Rückseite\"]");
        answer("addNote", "77");

        assertThat(client.storeSound("a.mp3", new byte[] {1, 2, 3})).isEqualTo("a.mp3");
        assertThat(client.addNote("Test", "Haus", "house")).contains(77L);
        verifySent("""
                {"action": "storeMediaFile", "version": 6, "params": {"filename": "a.mp3", "data": "AQID"}}""");
        verifySent("""
                {"action": "addNote", "version": 6, "params": {"note": {"deckName": "Test", "modelName": "Basic",
                 "fields": {"Vorderseite": "Haus", "Rückseite": "house"}, "tags": ["anki-vocab-ai"],
                 "options": {"allowDuplicate": false}}}}""");
    }

    // ---------- errors ----------

    @Test
    void duplicateIsNotAnErrorButOtherProblemsAre() {
        answer("modelFieldNames", "[\"Front\", \"Back\"]");
        stub("addNote", okJson("{\"result\": null, \"error\": \"cannot create note because it is a duplicate\"}"));
        assertThat(client.addNote("Test", "Haus", "house")).isEmpty();

        stub("addNote", okJson("{\"result\": null, \"error\": \"deck was not found: Test\"}"));
        assertThat(failureOf(() -> client.addNote("Test", "Haus", "house")))
                .hasMessage("Anki answered: deck was not found: Test")
                .returns(false, AnkiException::isUnreachable);

        answer("modelFieldNames", "[\"Text\"]");
        assertThat(failureOf(() -> client.addNote("Test", "Haus", "house")))
                .hasMessage("Anki answered: the note type \"Basic\" needs two fields");
    }

    @Test
    void anotherProgramOnThePortOfAnkiIsNoticed() {
        for (String body : List.of("{\"result\": []}", "{\"error\": null}", "[]")) {
            stub("deckNames", okJson(body));
            assertThat(failureOf(client::deckNames)).hasMessageContaining("not from AnkiConnect");
        }
        stub("deckNames", aResponse().withStatus(200));
        assertThat(failureOf(client::deckNames)).hasMessageContaining("not from AnkiConnect");
    }

    @Test
    void closedSlowOrBrokenAnkiIsUnreachable() {
        for (ResponseDefinitionBuilder response : List.of(aResponse().withStatus(500), okJson("{\"result\":"),
                aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER),
                okJson("{\"result\": [], \"error\": null}").withFixedDelay(5000))) {
            stub("deckNames", response);
            assertThat(failureOf(client::deckNames)).hasMessageStartingWith("Anki does not answer.")
                    .returns(true, AnkiException::isUnreachable);
        }
        // These were four failures, so Anki is left alone now.
        assertThat(failureOf(client::deckNames)).hasMessageContaining("several times")
                .returns(true, AnkiException::isUnreachable);
        assertThat(circuits.ankiState()).isEqualTo(CircuitState.PAUSED);
        assertThat(ANKI.findAll(postRequestedFor(anyUrl()))).hasSize(4);
        assertThat(circuits.aiAcceptsCalls()).isTrue();
    }

    @Test
    void refusalsOfAnkiDoNotOpenTheCircuit() {
        stub("deckNames", okJson("{\"result\": null, \"error\": \"collection is not available\"}"));
        for (int i = 0; i < 20; i++) {
            assertThat(failureOf(client::deckNames).isUnreachable()).isFalse();
        }
        assertThat(circuits.ankiState()).isEqualTo(CircuitState.OK);
    }

    @Test
    void serverWithoutAnkiPointsToTheScript() {
        assertThat(client.isEnabled()).isTrue();
        client = client(false);
        assertThat(client.isEnabled()).isFalse();
        assertThat(failureOf(client::deckNames)).hasMessageContaining("anki-sync")
                .returns(true, AnkiException::isUnreachable);
        assertThat(ANKI.findAll(postRequestedFor(anyUrl()))).isEmpty();
    }

    // ---------- helpers ----------

    private static com.github.tomakehurst.wiremock.matching.StringValuePattern action(String name) {
        return matchingJsonPath("$[?(@.action == '" + name + "')]");
    }

    private static void answer(String action, String result) {
        stub(action, okJson("{\"result\": " + result + ", \"error\": null}"));
    }

    private static void stub(String action, ResponseDefinitionBuilder response) {
        ANKI.stubFor(post(anyUrl()).withRequestBody(action(action)).willReturn(response));
    }

    private static void verifySent(String json) {
        ANKI.verify(postRequestedFor(anyUrl()).withRequestBody(equalToJson(json)));
    }

    private static AnkiException failureOf(ThrowingCallable call) {
        AnkiException failure = catchThrowableOfType(AnkiException.class, call);
        assertThat(failure).isNotNull();
        return failure;
    }
}
