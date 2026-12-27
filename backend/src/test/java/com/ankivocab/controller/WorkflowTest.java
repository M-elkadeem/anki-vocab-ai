package com.ankivocab.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ankivocab.FakeAiService;
import com.ankivocab.FakeAiService.Call;
import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.client.Circuits;
import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.security.JwtService;
import com.ankivocab.service.GenerationWorkers;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

/** From the list of words to the approved card, with real background workers and a fake AI. */
@SpringBootTest(properties = "app.generation.enabled=true")
@Import(TestcontainersConfiguration.class)
class WorkflowTest {

    private static final FakeAiService AI = new FakeAiService();

    @DynamicPropertySource
    static void useTheFakeAi(DynamicPropertyRegistry registry) {
        registry.add("app.ai.url", AI::url);
    }

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwtService;
    @Autowired private Circuits circuits;
    @Autowired private GenerationWorkers workers;

    private MockMvc mockMvc;
    private long deckId;

    @BeforeEach
    void startWithAnEmptyDeck() {
        AI.reset();
        circuits.reset();
        jdbc.execute("truncate users, audio_clips cascade");
        mockMvc = mockMvcFor("anna@example.com");
        Long userId = jdbc.queryForObject("select id from users", Long.class);
        deckId = jdbc.queryForObject("""
                insert into decks (user_id, name, learning_language, meaning_language, level)
                values (?, 'Lektion 7', 'de', 'en', 'A1') returning id""", Long.class, userId);
    }

    // ---------- generation ----------

    @Test
    void wordsBecomeCardsInTheBackground() throws Exception {
        long batch = finishedBatch("Haus", "Hund");

        mockMvc.perform(get("/api/batches/{id}", batch))
                .andExpect(jsonPath("$.finished").value(true))
                .andExpect(jsonPath("$.cardsPerStatus.PENDING_REVIEW").value(2));
        mockMvc.perform(get("/api/cards/{id}", card("Haus")))
                .andExpect(jsonPath("$.meaning").value("meaning of Haus"))
                .andExpect(jsonPath("$.exampleSentence").value("Satz mit Haus."))
                .andExpect(jsonPath("$.wordType").value("noun"))
                .andExpect(jsonPath("$.notes").value("das Haus"))
                .andExpect(jsonPath("$.problem").isEmpty())
                .andExpect(jsonPath("$.aiChangesLeft").value(10));
        mockMvc.perform(get("/api/cards/{id}/history", card("Haus")))
                .andExpect(jsonPath("$[*].newStatus",
                        contains("NEW", "GENERATING", "GENERATED", "PENDING_REVIEW")))
                .andExpect(jsonPath("$[0].oldStatus").isEmpty());
        Call sent = AI.calls("/generate").getFirst();
        assertThat(sent.read("learningLanguage")).isEqualTo("de");
        assertThat(sent.read("meaningLanguage")).isEqualTo("en");
        assertThat(sent.read("level")).isEqualTo("A1");
    }

    @Test
    void manyWordsAreSharedByFourWorkersAndEachIsMadeOnce() throws Exception {
        AI.delayMillis = 20;
        String[] words = IntStream.range(0, 40).mapToObj(i -> "Wort" + i).toArray(String[]::new);

        finishedBatch(words);

        assertThat(AI.calls("/generate")).extracting(call -> call.read("word"))
                .containsExactlyInAnyOrder(words);
        assertThat(AI.mostAtOnce.get()).isBetween(2, 4);
        assertThat(count("PENDING_REVIEW")).isEqualTo(40);
    }

    @Test
    void batchAnswersBeforeTheCardsAreReady() throws Exception {
        AI.delayMillis = 300;
        long batch = submit("Haus");

        mockMvc.perform(get("/api/batches/{id}", batch)).andExpect(jsonPath("$.finished").value(false));
        // The word is being worked on, so nobody may change or approve the card now.
        act("approve", card("Haus")).andExpect(status().isConflict());
        waitUntilFinished();
    }

    @Test
    void cardsFailWithAReasonWhenTheAiIsOffAndCanBeTriedAgain() throws Exception {
        AI.aiDown = true;
        long batch = finishedBatch("Haus", "Hund");
        mockMvc.perform(get("/api/cards/{id}", card("Haus")))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("The AI provider cannot be reached"));

        AI.aiDown = false;
        act("retry", card("Haus")).andExpect(jsonPath("$.status").value("NEW"));
        mockMvc.perform(post("/api/batches/{id}/retry-all", batch)).andExpect(jsonPath("$.retried").value(1));
        waitUntilFinished();

        mockMvc.perform(get("/api/cards/{id}", card("Haus")))
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.failureReason").isEmpty());
        assertThat(count("PENDING_REVIEW")).isEqualTo(2);
        act("retry", card("Haus")).andExpect(status().isConflict());
    }

    @Test
    void failedCardCanBeWrittenByHand() throws Exception {
        AI.aiDown = true;
        finishedBatch("Haus");
        long id = card("Haus");

        edit(id, "\"meaning\": \"house\", \"exampleSentence\": \"Das Haus ist alt.\"")
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.failureReason").isEmpty())
                .andExpect(jsonPath("$.wordAudioUrl").isNotEmpty())
                .andExpect(jsonPath("$.sentenceAudioUrl").isNotEmpty());
        act("approve", id).andExpect(status().isOk());
    }

    // ---------- audio ----------

    @Test
    void audioLinksPlayWithoutALogin() throws Exception {
        finishedBatch("Haus");
        String json = body(mockMvc.perform(get("/api/cards/{id}", card("Haus"))));
        MockMvc notLoggedIn = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        String word = JsonPath.read(json, "$.wordAudioUrl");
        notLoggedIn.perform(get(URI.create(word)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("audio/mpeg"))
                .andExpect(content().string("mp3 of das Haus"));
        String sentence = JsonPath.read(json, "$.sentenceAudioUrl");
        notLoggedIn.perform(get(URI.create(sentence)).header(HttpHeaders.RANGE, "bytes=0-2"))
                .andExpect(status().isPartialContent())
                .andExpect(content().string("mp3"));

        // The link opens this one sound and nothing else.
        String token = word.substring(word.lastIndexOf('/') + 1);
        notLoggedIn.perform(get("/api/cards").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
        notLoggedIn.perform(get("/api/audio/" + token.substring(0, token.length() - 4) + "AAAA"))
                .andExpect(status().isNotFound());
        String login = jwtService.createToken(users.findByEmail("anna@example.com").orElseThrow());
        notLoggedIn.perform(get("/api/audio/" + login)).andExpect(status().isNotFound());
    }

    @Test
    void missingAudioIsAProblemThatRetryFixesWithoutAskingTheAiAgain() throws Exception {
        AI.audioDown = true;
        long batch = finishedBatch("Haus");
        mockMvc.perform(get("/api/cards/{id}", card("Haus")))
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.problem").value("NO_AUDIO"))
                .andExpect(jsonPath("$.meaning").value("meaning of Haus"));

        AI.audioDown = false;
        mockMvc.perform(post("/api/batches/{id}/retry-all", batch)).andExpect(jsonPath("$.retried").value(1));
        waitUntilFinished();

        mockMvc.perform(get("/api/cards/{id}", card("Haus")))
                .andExpect(jsonPath("$.problem").isEmpty())
                .andExpect(jsonPath("$.wordAudioUrl").isNotEmpty())
                .andExpect(jsonPath("$.sentenceAudioUrl").isNotEmpty());
        assertThat(AI.calls("/generate")).hasSize(1);
        assertThat(AI.calls("/audio").getLast().read("text")).isEqualTo("Satz mit Haus.");
    }

    @Test
    void languageWithoutAVoiceIsNotAProblem() throws Exception {
        AI.noVoice = true;
        finishedBatch("Haus");

        mockMvc.perform(get("/api/cards/{id}", card("Haus")))
                .andExpect(jsonPath("$.problem").isEmpty())
                .andExpect(jsonPath("$.wordAudioUrl").isEmpty());
    }

    // ---------- decisions ----------

    @Test
    void approveRejectAndReopen() throws Exception {
        finishedBatch("Haus");
        long id = card("Haus");

        act("approve", id).andExpect(jsonPath("$.status").value("APPROVED"));
        act("approve", id).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("A card with status APPROVED cannot become APPROVED"));
        act("reject", id).andExpect(status().isConflict());
        act("reopen", id).andExpect(jsonPath("$.status").value("PENDING_REVIEW"));
        act("reject", id).andExpect(jsonPath("$.status").value("REJECTED"));
        act("reopen", id).andExpect(jsonPath("$.status").value("PENDING_REVIEW"));

        mockMvc.perform(get("/api/cards/{id}/history", id)).andExpect(jsonPath("$", hasSize(8)));
    }

    @Test
    void approveAllLeavesOutCardsThatNeedTheUser() throws Exception {
        long batch = finishedBatch("Hund", "Katze", "Huas", "xqzt", "Maus");
        act("reject", card("Maus"));
        jdbc.update("update cards set problem = 'NO_AUDIO' where word = 'Katze'");

        mockMvc.perform(post("/api/batches/{id}/approve-all", batch))
                .andExpect(jsonPath("$.approved").value(1))
                .andExpect(jsonPath("$.leftOut[*].word", contains("Katze", "Huas", "xqzt")))
                .andExpect(jsonPath("$.leftOut[*].reason", contains("The audio is missing",
                        "The word is unknown. Did you mean \"Haus\"?", "The word is unknown")));
        assertThat(statusOf("Hund")).isEqualTo("APPROVED");
        assertThat(statusOf("Maus")).isEqualTo("REJECTED");
        mockMvc.perform(post("/api/batches/{id}/approve-all", batch)).andExpect(jsonPath("$.approved").value(0));
    }

    // ---------- typing mistakes ----------

    @Test
    void acceptedSuggestionReplacesTheWordAndMakesTheCard() throws Exception {
        finishedBatch("Huas");
        long id = card("Huas");
        mockMvc.perform(get("/api/cards/{id}", id))
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.problem").value("UNKNOWN_WORD"))
                .andExpect(jsonPath("$.suggestion").value("Haus"))
                .andExpect(jsonPath("$.meaning").isEmpty());
        act("approve", id).andExpect(status().isConflict());
        act("new-version", id).andExpect(status().isConflict());

        act("accept-suggestion", id).andExpect(jsonPath("$.word").value("Haus"));
        waitUntilFinished();

        mockMvc.perform(get("/api/cards/{id}", id))
                .andExpect(jsonPath("$.meaning").value("meaning of Haus"))
                .andExpect(jsonPath("$.problem").isEmpty())
                .andExpect(jsonPath("$.suggestion").isEmpty());
        act("accept-suggestion", id).andExpect(status().isConflict());
        // The deck now really has the corrected word.
        send(post("/api/batches"), batchJson("Haus")).andExpect(jsonPath("$.skippedWords", contains("Haus")));
    }

    @Test
    void suggestionThatTheDeckAlreadyHasIsAConflict() throws Exception {
        finishedBatch("Haus", "Huas");

        act("accept-suggestion", card("Huas")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("already has a card for \"Haus\"")));
        act("reject", card("Huas")).andExpect(status().isOk());
    }

    @Test
    void unknownWordCanBeKeptByWritingTheCardByHand() throws Exception {
        finishedBatch("xqzt");

        edit(card("xqzt"), "\"meaning\": \"slang\", \"exampleSentence\": \"Das ist xqzt.\"")
                .andExpect(jsonPath("$.problem").isEmpty());
        act("approve", card("xqzt")).andExpect(status().isOk());
    }

    // ---------- changes and undo ----------

    @Test
    void askAiCanBeRepeatedAndUndone() throws Exception {
        finishedBatch("Haus");
        long id = card("Haus");

        askAi(id, "work").andExpect(jsonPath("$.meaning").value("new meaning"))
                .andExpect(jsonPath("$.exampleSentence").value("Neuer Satz: work."))
                .andExpect(jsonPath("$.aiChangesLeft").value(9));
        askAi(id, "holidays").andExpect(jsonPath("$.exampleSentence").value("Neuer Satz: holidays."));
        assertThat(AI.calls("/revise").getLast().read("exampleSentence")).isEqualTo("Neuer Satz: work.");
        assertThat(playSentence(id)).isEqualTo("mp3 of Neuer Satz: holidays.");

        act("undo", id).andExpect(jsonPath("$.exampleSentence").value("Neuer Satz: work."));
        act("undo", id).andExpect(jsonPath("$.exampleSentence").value("Satz mit Haus."))
                .andExpect(jsonPath("$.meaning").value("meaning of Haus"))
                .andExpect(jsonPath("$.aiChangesLeft").value(8));
        assertThat(playSentence(id)).isEqualTo("mp3 of Satz mit Haus.");
        act("undo", id).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("There is nothing to undo"));
    }

    @Test
    void newVersionSendsNoRequest() throws Exception {
        finishedBatch("Haus");
        act("new-version", card("Haus")).andExpect(jsonPath("$.meaning").value("new meaning"));
        assertThat(AI.calls("/revise").getFirst().read("request")).isNull();
    }

    @Test
    void newSentenceByHandGetsNewAudioButANewMeaningDoesNot() throws Exception {
        finishedBatch("Haus");
        long id = card("Haus");
        int before = AI.calls("/audio").size();

        edit(id, "\"meaning\": \"building\"").andExpect(status().isOk());
        assertThat(AI.calls("/audio")).hasSize(before);
        edit(id, "\"exampleSentence\": \"Das Haus ist alt.\"").andExpect(status().isOk());
        assertThat(playSentence(id)).isEqualTo("mp3 of Das Haus ist alt.");

        AI.audioDown = true;
        edit(id, "\"exampleSentence\": \"Das Haus ist neu.\"")
                .andExpect(jsonPath("$.sentenceAudioUrl").isEmpty())
                .andExpect(jsonPath("$.problem").value("NO_AUDIO"));
        act("undo", id).andExpect(jsonPath("$.problem").isEmpty());
        assertThat(playSentence(id)).isEqualTo("mp3 of Das Haus ist alt.");
    }

    @Test
    void requestThatIsNotAboutTheCardChangesNothing() throws Exception {
        finishedBatch("Haus");
        askAi(card("Haus"), "Who won the match?").andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("can only change this card")));

        mockMvc.perform(get("/api/cards/{id}", card("Haus")))
                .andExpect(jsonPath("$.meaning").value("meaning of Haus"))
                .andExpect(jsonPath("$.aiChangesLeft").value(9));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 301})
    void requestHasALengthLimit(int length) throws Exception {
        finishedBatch("Haus");
        askAi(card("Haus"), "x".repeat(length)).andExpect(status().isBadRequest());
        assertThat(AI.calls("/revise")).isEmpty();
    }

    @Test
    void failedAiChangeIsNotCounted() throws Exception {
        finishedBatch("Haus");
        AI.aiDown = true;

        askAi(card("Haus"), "shorter").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("The AI provider cannot be reached"));
        mockMvc.perform(get("/api/cards/{id}", card("Haus"))).andExpect(jsonPath("$.aiChangesLeft").value(10));
    }

    @Test
    void tenAiChangesPerCardEvenWithManyRequestsAtOnce() throws Exception {
        finishedBatch("Haus");
        long id = card("Haus");
        AI.delayMillis = 50;
        Callable<Integer> request = () -> askAi(id, "shorter").andReturn().getResponse().getStatus();

        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            for (Future<Integer> answer : threads.invokeAll(IntStream.range(0, 16).mapToObj(i -> request).toList())) {
                assertThat(answer.get()).isIn(200, 409);
            }
        }
        assertThat(AI.calls("/revise")).hasSize(10);
        askAi(id, "shorter").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("10 times")));
    }

    @Test
    void approvalDuringAnAiChangeIsNotOverwritten() throws Exception {
        finishedBatch("Haus");
        long id = card("Haus");
        AI.duringRevision = () -> {
            try {
                act("approve", id).andExpect(status().isOk());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };

        askAi(id, "shorter").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("changed in the meantime")));
        mockMvc.perform(get("/api/cards/{id}", id))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.meaning").value("meaning of Haus"));
    }

    // ---------- restart ----------

    @Test
    void unfinishedCardsAreContinuedAfterARestart() throws Exception {
        finishedBatch("Haus", "Hund", "Katze");
        AI.reset();
        workers.stop();
        // What a sudden stop leaves behind: one card without text, one without audio, one still waiting.
        jdbc.update("update cards set status = 'GENERATING', meaning = null, word_audio_id = null, "
                + "sentence_audio_id = null where word = 'Haus'");
        jdbc.update("update cards set status = 'GENERATED', sentence_audio_id = null where word = 'Hund'");
        jdbc.update("update cards set status = 'NEW', meaning = null where word = 'Katze'");

        workers.start();
        waitUntilFinished();

        assertThat(count("PENDING_REVIEW")).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from cards where meaning is null or word_audio_id is null "
                + "or sentence_audio_id is null", Long.class)).isZero();
        // Hund already had its text, so the AI was not paid twice.
        assertThat(AI.calls("/generate")).extracting(call -> call.read("word"))
                .containsExactlyInAnyOrder("Haus", "Katze");
    }

    @Test
    void stopWaitsForTheCurrentCardAndKeepsTheOthersWaiting() throws Exception {
        AI.delayMillis = 100;
        submit(IntStream.range(0, 12).mapToObj(i -> "Wort" + i).toArray(String[]::new));
        await().until(() -> !AI.calls.isEmpty());

        workers.stop();
        assertThat(count("GENERATING") + count("GENERATED")).isZero();
        assertThat(count("NEW")).isPositive();

        workers.start();
        waitUntilFinished();
        assertThat(AI.calls("/generate")).hasSize(12);
    }

    // ---------- ownership ----------

    @Test
    void nobodyElseCanTouchTheCards() throws Exception {
        long batch = finishedBatch("Haus");
        long id = card("Haus");
        MockMvc anna = mockMvc;
        mockMvc = mockMvcFor("ben@example.com");

        for (String action : List.of("approve", "reject", "reopen", "retry", "accept-suggestion", "new-version", "undo")) {
            act(action, id).andExpect(status().isNotFound());
        }
        askAi(id, "shorter").andExpect(status().isNotFound());
        mockMvc.perform(get("/api/cards/{id}/history", id)).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/batches/{id}/approve-all", batch)).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/batches/{id}/retry-all", batch)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/cards").param("batchId", String.valueOf(batch)))
                .andExpect(jsonPath("$.totalItems").value(0));
        assertThat(AI.calls("/revise")).isEmpty();
        anna.perform(get("/api/cards").param("batchId", String.valueOf(batch)))
                .andExpect(jsonPath("$.items[0].status").value("PENDING_REVIEW"));
    }

    // ---------- helpers ----------

    private MockMvc mockMvcFor(String email) {
        String token = jwtService.createToken(users.save(new User(email, "hash")));
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .build();
    }

    private long submit(String... words) throws Exception {
        Number id = JsonPath.read(body(send(post("/api/batches"), batchJson(words))
                .andExpect(status().isAccepted())), "$.id");
        return id.longValue();
    }

    private long finishedBatch(String... words) throws Exception {
        long id = submit(words);
        waitUntilFinished();
        return id;
    }

    private void waitUntilFinished() {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20)).until(() ->
                count("NEW") + count("GENERATING") + count("GENERATED") == 0);
    }

    private long count(String status) {
        return jdbc.queryForObject("select count(*) from cards where status = ?", Long.class, status);
    }

    private long card(String word) {
        return jdbc.queryForObject("select id from cards where word = ?", Long.class, word);
    }

    private String statusOf(String word) {
        return jdbc.queryForObject("select status from cards where word = ?", String.class, word);
    }

    private ResultActions act(String action, long cardId) throws Exception {
        return mockMvc.perform(post("/api/cards/{id}/" + action, cardId));
    }

    private ResultActions askAi(long cardId, String request) throws Exception {
        return send(post("/api/cards/{id}/ask-ai", cardId), "{\"request\": \"" + request + "\"}");
    }

    private ResultActions edit(long cardId, String fields) throws Exception {
        Long version = jdbc.queryForObject("select version from cards where id = ?", Long.class, cardId);
        return send(patch("/api/cards/{id}", cardId), "{\"version\": " + version + ", " + fields + "}");
    }

    private String playSentence(long cardId) throws Exception {
        String url = JsonPath.read(body(mockMvc.perform(get("/api/cards/{id}", cardId))), "$.sentenceAudioUrl");
        return body(mockMvc.perform(get(URI.create(url))));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private String batchJson(String... words) {
        return "{\"deckId\": " + deckId + ", \"words\": [\"" + String.join("\", \"", words) + "\"]}";
    }
}
