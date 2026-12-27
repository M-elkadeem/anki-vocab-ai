package com.ankivocab.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ankivocab.FakeAnki;
import com.ankivocab.FakeAnki.Note;
import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.client.Circuits;
import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Sending, skipping and importing, with a fake Anki. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AnkiTest {

    private static final FakeAnki ANKI = new FakeAnki();
    private static final String IMPORT_ALL =
            "{\"learningLanguage\": \"de\", \"meaningLanguage\": \"en\", \"level\": \"A1\"}";

    @DynamicPropertySource
    static void useTheFakeAnki(DynamicPropertyRegistry registry) {
        registry.add("app.anki.url", ANKI::url);
    }

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwtService;
    @Autowired private Circuits circuits;

    private MockMvc mockMvc;
    private long deckId;

    @BeforeEach
    void startWithAnEmptyDeck() {
        ANKI.reset();
        circuits.reset();
        jdbc.execute("truncate users, audio_clips cascade");
        mockMvc = mockMvcFor("anna@example.com");
        deckId = createDeck("anna@example.com", "Lektion 7");
    }

    /** The promise to the user: what is in Anki stays as it is. */
    @AfterEach
    void onlyReadsAndAdds() {
        assertThat(ANKI.actions).isSubsetOf("deckNames", "createDeck", "findNotes", "notesInfo", "getDecks",
                "modelFieldNames", "storeMediaFile", "addNote");
    }

    // ---------- choosing the deck ----------

    @Test
    void choosesAnExistingDeckOrCreatesANewOne() throws Exception {
        ANKI.decks.add("Lektion 7");
        mockMvc.perform(get("/api/anki/decks")).andExpect(jsonPath("$", contains("Default", "Lektion 7")));

        chooseDeck("lektion 7", false).andExpect(jsonPath("$.ankiDeck").value("Lektion 7"));
        chooseDeck("Tset", false).andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("no deck \"Tset\"")));
        send(put("/api/decks/{id}/anki-deck", deckId), "{\"ankiDeck\": \"Tset\"}").andExpect(status().is(422));
        assertThat(ANKI.decks).doesNotContain("Tset");
        chooseDeck("Test", true).andExpect(status().isOk()).andExpect(jsonPath("$.ankiDeck").value("Test"));
        assertThat(ANKI.decks).contains("Test");
        mockMvc.perform(get("/api/decks")).andExpect(jsonPath("$[0].ankiDeck").value("Test"));
    }

    @Test
    void deckInACollectionCanBeConnectedToo() throws Exception {
        jdbc.update("insert into collections (user_id, name) select id, 'Menschen' from users");
        jdbc.update("update decks set collection_id = (select id from collections)");
        chooseDeck("Default", false).andExpect(status().isOk()).andExpect(jsonPath("$.collectionId").isNumber());
    }

    // ---------- sending ----------

    @Test
    void sendsApprovedCardsWithTextAndAudio() throws Exception {
        long haus = card("Haus", "APPROVED", "sound of Haus");
        card("Hund", "PENDING_REVIEW", null);
        chooseDeck("Test", true);

        sendDeck().andExpect(jsonPath("$.ankiDeck").value("Test"))
                .andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.notSent", empty()));

        Note note = ANKI.notes.getFirst();
        String file = ANKI.media.keySet().iterator().next();
        assertThat(note.deck()).isEqualTo("Test");
        assertThat(note.type()).isEqualTo("Basic");
        assertThat(note.fields()).containsExactly("Haus [sound:" + file + "]",
                "meaning &lt; of Haus<br><br><i>Satz mit Haus.</i> [sound:" + file + "]<br><br><small>das Haus</small>");
        assertThat(note.tags()).containsExactly("anki-vocab-ai");
        assertThat(ANKI.media.get(file)).asString(StandardCharsets.UTF_8).isEqualTo("sound of Haus");
        mockMvc.perform(get("/api/cards/{id}", haus))
                .andExpect(jsonPath("$.status").value("PUSHED"))
                .andExpect(jsonPath("$.ankiNoteId").value(note.id()));
        mockMvc.perform(get("/api/cards/{id}/history", haus))
                .andExpect(jsonPath("$[0].newStatus").value("PUSHED"));

        sendDeck().andExpect(jsonPath("$.sent").value(0));
        assertThat(ANKI.notes).hasSize(1);
    }

    @Test
    void sendsOneCard() throws Exception {
        long haus = card("Haus", "APPROVED", null);
        long hund = card("Hund", "PENDING_REVIEW", null);
        sendCard(haus).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("/api/decks/" + deckId + "/anki-deck")));
        chooseDeck("Default", false);

        sendCard(haus).andExpect(jsonPath("$.status").value("PUSHED"));
        sendCard(haus).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("This card is already in Anki"));
        sendCard(hund).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("PENDING_REVIEW")));
        assertThat(ANKI.notes).hasSize(1);
    }

    @Test
    void manyClicksAtOnceAddTheCardOnce() throws Exception {
        long haus = card("Haus", "APPROVED", "sound of Haus");
        chooseDeck("Default", false);
        Callable<Integer> click = () -> sendDeck().andExpect(jsonPath("$.notSent", empty()))
                .andReturn().getResponse().getStatus();

        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            for (Future<Integer> answer : threads.invokeAll(Collections.nCopies(8, click))) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }
        assertThat(ANKI.notes).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from card_status_history where card_id = ?",
                Long.class, haus)).isEqualTo(1);
    }

    @Test
    void secondClickDuringTheFirstOneIsNotAnError() throws Exception {
        long haus = card("Haus", "APPROVED", null);
        chooseDeck("Default", false);
        ANKI.beforeNextAdd = () -> {
            try {
                sendCard(haus).andExpect(status().isOk());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };

        sendCard(haus).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUSHED"));
        assertThat(ANKI.notes).hasSize(1);
    }

    @Test
    void cardIsConnectedIfTheBackendStoppedBeforeItCouldSaveTheResult() throws Exception {
        long haus = card("Haus", "APPROVED", "sound of Haus");
        chooseDeck("Default", false);
        sendDeck();
        jdbc.update("update cards set status = 'APPROVED', anki_note_id = null");

        sendDeck().andExpect(jsonPath("$.sent").value(1));
        assertThat(ANKI.notes).hasSize(1);
        mockMvc.perform(get("/api/cards/{id}", haus))
                .andExpect(jsonPath("$.ankiNoteId").value(ANKI.notes.getFirst().id()));
    }

    @Test
    void wordThatAnkiAlreadyHasStaysApproved() throws Exception {
        ANKI.add("Lektion 3", "Basic", "das Haus [sound:x.mp3]", "house");
        long haus = card("Haus", "APPROVED", null);
        card("Hund", "APPROVED", null);
        chooseDeck("Default", false);

        sendDeck().andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.notSent[0].cardId").value(haus))
                .andExpect(jsonPath("$.notSent[0].reason")
                        .value("Anki already has \"das Haus\" in the deck \"Lektion 3\""));
        sendCard(haus).andExpect(status().isConflict());
        assertThat(ANKI.notes).hasSize(2);
        mockMvc.perform(get("/api/cards/{id}", haus)).andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void closedAnkiLosesNothing() throws Exception {
        long haus = card("Haus", "APPROVED", null);
        card("Hund", "APPROVED", null);
        card("Katze", "APPROVED", null);
        chooseDeck("Default", false);

        ANKI.closed = true;
        sendDeck().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail", containsString("Open Anki")));
        mockMvc.perform(get("/api/anki/decks")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/api/cards/{id}", haus)).andExpect(jsonPath("$.status").value("APPROVED"));

        // Closed in the middle of the work.
        ANKI.closed = false;
        ANKI.closeAfter = 1;
        sendDeck().andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.notSent[*].word", contains("Hund", "Katze")));
        ANKI.closeAfter = Integer.MAX_VALUE;
        sendDeck().andExpect(jsonPath("$.sent").value(2));
        assertThat(ANKI.notes).hasSize(3);
    }

    @Test
    void deckThatWasDeletedInAnkiIsReported() throws Exception {
        card("Haus", "APPROVED", null);
        chooseDeck("Test", true);
        ANKI.decks.remove("Test");
        sendDeck().andExpect(jsonPath("$.sent").value(0))
                .andExpect(jsonPath("$.notSent[0].reason", containsString("deck was not found")));
    }

    // ---------- words that are already in Anki ----------

    @Test
    void wordsInAnkiAreSkippedBeforeTheAiIsAsked() throws Exception {
        ANKI.add("Lektion 3", "Basic", "das Haus (Pl. die Häuser) [sound:x.mp3]", "house");
        card("Brot", "APPROVED", null);

        send(post("/api/batches"), "{\"deckId\": " + deckId + ", \"words\": [\"Haus\", \"Hund\", \"Brot\"]}")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.createdCards").value(1))
                .andExpect(jsonPath("$.skippedWords", contains("Brot")))
                .andExpect(jsonPath("$.alreadyInAnki[0].word").value("Haus"))
                .andExpect(jsonPath("$.alreadyInAnki[0].ankiWord").value("das Haus (Pl. die Häuser)"))
                .andExpect(jsonPath("$.alreadyInAnki[0].ankiDeck").value("Lektion 3"))
                .andExpect(jsonPath("$.ankiChecked").value(true));
        assertThat(jdbc.queryForList("select word from cards where status = 'NEW'", String.class))
                .containsExactly("Hund");
    }

    @Test
    void batchAlsoWorksWhileAnkiIsClosed() throws Exception {
        ANKI.closed = true;
        send(post("/api/batches"), "{\"deckId\": " + deckId + ", \"words\": [\"Haus\"]}")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.createdCards").value(1))
                .andExpect(jsonPath("$.ankiChecked").value(false));
    }

    // ---------- import ----------

    @Test
    void importsAllDecksOnceAndOnlyReads() throws Exception {
        ANKI.add("Lektion 7", "Basic", "der Hafen [sound:a.mp3]",
                "harbor<br><br><i>Das Schiff ist im Hafen.</i> [sound:b.mp3]");
        ANKI.add("Lektion 7", "Basic", "der Hafen [sound:c.mp3]", "port");
        ANKI.add("leck 1,2::left_vocabs", "Basic", "essen", "to eat");
        ANKI.add("leck 1,2::left_vocabs", "Cloze", "{{c1::Haus}}", "");
        ANKI.add("leck 1,2::left_vocabs", "EEW", "a", "b", "c");
        ANKI.add("leck 1,2::left_vocabs", "Basic", "x".repeat(101), "too long");
        ANKI.actions.clear();

        importAnki(IMPORT_ALL).andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(2))
                .andExpect(jsonPath("$.decks[*].ankiDeck", contains("Lektion 7", "leck 1,2::left_vocabs")))
                // The deck with the same name is used, and the other one is new.
                .andExpect(jsonPath("$.decks[0].deckId").value(deckId))
                .andExpect(jsonPath("$.decks[0].alreadyHere").value(1))
                .andExpect(jsonPath("$.decks[1].imported").value(1))
                .andExpect(jsonPath("$.decks[1].notImported.length()").value(3));
        assertThat(ANKI.actions).containsOnly("deckNames", "findNotes", "notesInfo");

        mockMvc.perform(get("/api/cards").param("deckId", String.valueOf(deckId)))
                .andExpect(jsonPath("$.items[0].word").value("der Hafen"))
                .andExpect(jsonPath("$.items[0].meaning").value("harbor"))
                .andExpect(jsonPath("$.items[0].exampleSentence").value("Das Schiff ist im Hafen."))
                .andExpect(jsonPath("$.items[0].status").value("PUSHED"))
                .andExpect(jsonPath("$.items[0].ankiNoteId").value(1000));
        mockMvc.perform(get("/api/decks")).andExpect(jsonPath("$[*].ankiDeck", contains("Lektion 7", "leck 1,2::left_vocabs")));

        importAnki(IMPORT_ALL).andExpect(jsonPath("$.imported").value(0));
        assertThat(jdbc.queryForObject("select count(*) from decks", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from cards", Long.class)).isEqualTo(2);
    }

    @Test
    void importsOnlyTheChosenDeckAndKnowsItsOwnCards() throws Exception {
        card("Haus", "APPROVED", null);
        chooseDeck("Test", true);
        sendDeck();
        ANKI.add("Lektion 3", "Basic", "essen", "to eat");

        importAnki(IMPORT_ALL.replace("{", "{\"ankiDecks\": [\"Test\"], "))
                .andExpect(jsonPath("$.imported").value(0))
                .andExpect(jsonPath("$.decks[0].deckId").value(deckId))
                .andExpect(jsonPath("$.decks[0].alreadyHere").value(1));
        // Connected to another deck in the meantime. No empty deck "Test" is created in the app.
        chooseDeck("Default", false);
        importAnki(IMPORT_ALL.replace("{", "{\"ankiDecks\": [\"Test\"], "))
                .andExpect(jsonPath("$.decks[0].deckId").isEmpty())
                .andExpect(jsonPath("$.decks[0].alreadyHere").value(1));
        assertThat(jdbc.queryForObject("select count(*) from decks", Long.class)).isEqualTo(1);
        importAnki(IMPORT_ALL.replace("{", "{\"ankiDecks\": [\"Lektoin 3\"], ")).andExpect(status().is(422));
    }

    @Test
    void twoImportsAtOnceDoNotDoubleAnything() throws Exception {
        ANKI.add("Lektion 3", "Basic", "essen", "to eat");
        Callable<Integer> click = () -> importAnki(IMPORT_ALL).andReturn().getResponse().getStatus();
        try (ExecutorService threads = Executors.newFixedThreadPool(4)) {
            for (Future<Integer> answer : threads.invokeAll(Collections.nCopies(4, click))) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from decks", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from cards", Long.class)).isEqualTo(1);
    }

    // ---------- repeated requests ----------

    @Test
    void repeatedRequestWithTheSameKeyGetsTheSameAnswer() throws Exception {
        String haus = "{\"deckId\": " + deckId + ", \"words\": [\"Haus\"]}";
        String first = submit("key-1", haus).andExpect(status().isAccepted())
                .andExpect(header().string("Idempotency-Replayed", "false"))
                .andExpect(jsonPath("$.createdCards").value(1)).andReturn().getResponse().getContentAsString();

        assertThat(submit("key-1", haus).andExpect(status().isAccepted())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andReturn().getResponse().getContentAsString()).isEqualTo(first);
        submit("key-1", haus.replace("Haus", "Hund")).andExpect(status().is(422));
        submit("key-2", haus).andExpect(jsonPath("$.skippedWords", contains("Haus")));
        submit("a b", haus).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("idempotencyKey"));
        assertThat(jdbc.queryForObject("select count(*) from batches", Long.class)).isEqualTo(2);

        // Another user can use the same key.
        mockMvc = mockMvcFor("ben@example.com");
        submit("key-1", haus).andExpect(status().isNotFound());
    }

    @Test
    void failedRequestDoesNotUseUpItsKey() throws Exception {
        card("Haus", "APPROVED", null);
        chooseDeck("Default", false);
        ANKI.closed = true;
        sendDeck("key-1").andExpect(status().isServiceUnavailable());
        ANKI.closed = false;
        sendDeck("key-1").andExpect(jsonPath("$.sent").value(1));
        sendDeck("key-1").andExpect(jsonPath("$.sent").value(1))
                .andExpect(header().string("Idempotency-Replayed", "true"));
        sendDeck("key-2").andExpect(jsonPath("$.sent").value(0));
    }

    @Test
    void sameKeyManyTimesAtOnceDoesTheWorkOnce() throws Exception {
        String haus = "{\"deckId\": " + deckId + ", \"words\": [\"Haus\"]}";
        Callable<Integer> click = () -> submit("key-1", haus).andReturn().getResponse().getStatus();
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            for (Future<Integer> answer : threads.invokeAll(Collections.nCopies(8, click))) {
                // The stored answer, or "still being processed".
                assertThat(answer.get()).isIn(202, 409);
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from batches", Long.class)).isEqualTo(1);
        submit("key-1", haus).andExpect(jsonPath("$.createdCards").value(1));
    }

    @Test
    void requestThatWasCutOffCanBeRepeatedAfterFiveMinutes() throws Exception {
        String haus = "{\"deckId\": " + deckId + ", \"words\": [\"Haus\"]}";
        submit("key-1", haus);
        jdbc.update("update idempotency_keys set response = null");
        submit("key-1", haus).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("still being processed")));
        jdbc.update("update idempotency_keys set created_at = now() - interval '6 minutes'");
        submit("key-1", haus).andExpect(status().isAccepted()).andExpect(jsonPath("$.skippedWords", contains("Haus")));
    }

    // ---------- circuit breaker ----------

    @Test
    void ankiIsLeftAloneAfterSeveralFailures() throws Exception {
        ANKI.closed = true;
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(get("/api/anki/decks")).andExpect(jsonPath("$.detail", containsString("does not answer")));
        }
        mockMvc.perform(get("/api/anki/decks")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail", containsString("several times")));
        mockMvc.perform(get("/api/status")).andExpect(jsonPath("$.anki").value("PAUSED"))
                .andExpect(jsonPath("$.aiText").value("OK"));
    }

    // ---------- sync script ----------

    @Test
    void syncPlanUsesTheSameRulesAsSending() throws Exception {
        long haus = card("Haus", "APPROVED", "sound of Haus");
        long hund = card("Hund", "APPROVED", null);
        card("Katze", "PENDING_REVIEW", null);
        syncPlan("").andExpect(jsonPath("$.toAdd", empty()))
                .andExpect(jsonPath("$.notSent[0].reason", containsString("No deck in Anki is chosen")));
        chooseDeck("Test", true);
        ANKI.actions.clear();

        String plan = syncPlan("{\"id\": 1, \"deck\": \"Lektion 3\", \"fields\": [\"der Hund\", \"dog\"]}")
                .andExpect(jsonPath("$.toAdd[*].cardId", contains((int) haus)))
                .andExpect(jsonPath("$.toAdd[0].ankiDeck").value("Test"))
                .andExpect(jsonPath("$.toAdd[0].sounds.length()").value(2))
                .andExpect(jsonPath("$.notSent[0].cardId").value(hund))
                .andExpect(jsonPath("$.notSent[0].reason").value("Anki already has \"der Hund\" in the deck \"Lektion 3\""))
                .andReturn().getResponse().getContentAsString();
        // The server does not talk to Anki itself.
        assertThat(ANKI.actions).isEmpty();

        syncResult(haus, 77).andExpect(status().isNoContent());
        syncResult(haus, 77).andExpect(status().isNoContent());
        syncResult(hund - 1000, 78).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/cards/{id}", haus)).andExpect(jsonPath("$.status").value("PUSHED"))
                .andExpect(jsonPath("$.ankiNoteId").value(77));

        // The note was added, but the report to the server got lost.
        jdbc.update("update cards set status = 'APPROVED', anki_note_id = null where id = ?", haus);
        String front = JsonPath.read(plan, "$.toAdd[0].front");
        String back = JsonPath.read(plan, "$.toAdd[0].back");
        syncPlan("{\"id\": 77, \"deck\": \"Test\", \"fields\": [\"" + front + "\", \"" + back + "\"]}")
                .andExpect(jsonPath("$.toAdd[*].cardId", contains((int) hund)))
                .andExpect(jsonPath("$.alreadyThere").value(1));
        mockMvc.perform(get("/api/cards/{id}", haus)).andExpect(jsonPath("$.ankiNoteId").value(77));

        mockMvc = mockMvcFor("ben@example.com");
        syncPlan("").andExpect(jsonPath("$.toAdd", empty())).andExpect(jsonPath("$.notSent", empty()));
        syncResult(hund, 79).andExpect(status().isNotFound());
    }

    // ---------- ownership ----------

    @Test
    void nobodyElseCanUseTheDeckOrItsCards() throws Exception {
        long haus = card("Haus", "APPROVED", null);
        chooseDeck("Default", false);
        mockMvc = mockMvcFor("ben@example.com");

        chooseDeck("Default", false).andExpect(status().isNotFound());
        sendDeck().andExpect(status().isNotFound());
        sendCard(haus).andExpect(status().isNotFound());
        assertThat(ANKI.notes).isEmpty();
    }

    // ---------- helpers ----------

    private MockMvc mockMvcFor(String email) {
        String token = jwtService.createToken(users.save(new User(email, "hash")));
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .build();
    }

    private long createDeck(String email, String name) {
        return jdbc.queryForObject("""
                insert into decks (user_id, name, learning_language, meaning_language, level)
                select id, ?, 'de', 'en', 'A1' from users where email = ? returning id""", Long.class, name, email);
    }

    private long card(String word, String status, String sound) {
        Long clip = sound == null ? null : jdbc.queryForObject(
                "insert into audio_clips (mp3) values (?) returning id", Long.class,
                (Object) sound.getBytes(StandardCharsets.UTF_8));
        Long batch = jdbc.queryForObject(
                "insert into batches (user_id, deck_id) select user_id, id from decks where id = ? returning id",
                Long.class, deckId);
        return jdbc.queryForObject("""
                insert into cards (user_id, deck_id, batch_id, word, normalized_word, meaning, example_sentence,
                                   notes, status, word_audio_id, sentence_audio_id)
                select user_id, deck_id, id, ?, ?, ?, ?, ?, ?, ?, ? from batches where id = ? returning id""",
                Long.class, word, word, "meaning < of " + word, "Satz mit " + word + ".", "das " + word, status,
                clip, clip, batch);
    }

    private ResultActions chooseDeck(String name, boolean createNew) throws Exception {
        return send(put("/api/decks/{id}/anki-deck", deckId),
                "{\"ankiDeck\": \"" + name + "\", \"createNew\": " + createNew + "}");
    }

    private ResultActions sendDeck() throws Exception {
        return mockMvc.perform(post("/api/decks/{id}/send-to-anki", deckId));
    }

    private ResultActions sendDeck(String key) throws Exception {
        return mockMvc.perform(post("/api/decks/{id}/send-to-anki", deckId).header("Idempotency-Key", key));
    }

    private ResultActions submit(String key, String json) throws Exception {
        return send(post("/api/batches").header("Idempotency-Key", key), json);
    }

    private ResultActions syncPlan(String notes) throws Exception {
        return send(post("/api/sync/plan"), "{\"notes\": [" + notes + "]}");
    }

    private ResultActions syncResult(long cardId, long noteId) throws Exception {
        return send(post("/api/sync/result"), "{\"cardId\": " + cardId + ", \"ankiNoteId\": " + noteId + "}");
    }

    private ResultActions sendCard(long id) throws Exception {
        return mockMvc.perform(post("/api/cards/{id}/send-to-anki", id));
    }

    private ResultActions importAnki(String json) throws Exception {
        return send(post("/api/anki/import"), json);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
