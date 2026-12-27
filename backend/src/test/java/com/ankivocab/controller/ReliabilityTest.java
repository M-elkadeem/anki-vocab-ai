package com.ankivocab.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ankivocab.FakeAiService;
import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.client.CircuitState;
import com.ankivocab.client.Circuits;
import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** What happens while the AI service is down, with very short pauses. */
@SpringBootTest(properties = {"app.generation.enabled=true", "app.retry.first-pause=300ms",
        "app.retry.multiplier=2", "app.retry.max-attempts=3", "app.retry.check-every=50ms",
        "app.resilience.ai-pause=700ms"})
@Import(TestcontainersConfiguration.class)
class ReliabilityTest {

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

    private MockMvc mockMvc;
    private long deckId;

    @BeforeEach
    void startWithAnEmptyDeck() {
        AI.reset();
        circuits.reset();
        jdbc.execute("truncate users, audio_clips cascade");
        User user = users.save(new User("anna@example.com", "hash"));
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.createToken(user)))
                .build();
        deckId = jdbc.queryForObject("""
                insert into decks (user_id, name, learning_language, meaning_language, level)
                values (?, 'Lektion 7', 'de', 'en', 'A1') returning id""", Long.class, user.getId());
    }

    @Test
    void failedCardIsRepairedWithoutTheUser() throws Exception {
        AI.aiDown = true;
        long batch = submit("Haus");
        waitFor("FAILED", 1);
        mockMvc.perform(get("/api/batches/{id}", batch)).andExpect(jsonPath("$.waitingForRetry").value(1));
        mockMvc.perform(get("/api/cards")).andExpect(jsonPath("$.items[0].nextRetryAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].failedAttempts").value(1));

        AI.aiDown = false;
        waitFor("PENDING_REVIEW", 1);
        mockMvc.perform(get("/api/cards")).andExpect(jsonPath("$.items[0].nextRetryAt").isEmpty())
                .andExpect(jsonPath("$.items[0].failedAttempts").value(0))
                .andExpect(jsonPath("$.items[0].failureReason").isEmpty());
    }

    @Test
    void givesUpAfterTheLastAttemptUntilTheUserRetries() throws Exception {
        AI.aiDown = true;
        submit("Haus");
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "select count(*) from cards where status = 'FAILED' and next_retry_at is null", Long.class) == 1);
        assertThat(AI.calls("/generate")).hasSize(3);

        AI.aiDown = false;
        Long id = jdbc.queryForObject("select id from cards", Long.class);
        mockMvc.perform(post("/api/cards/{id}/retry", id)).andExpect(jsonPath("$.failedAttempts").value(0));
        waitFor("PENDING_REVIEW", 1);
    }

    @Test
    void circuitProtectsTheServiceAndAllCardsRecover() throws Exception {
        AI.aiDown = true;
        submit(IntStream.range(0, 30).mapToObj(i -> "Wort" + i).toArray(String[]::new));
        waitFor("FAILED", 30);

        // Four calls opened the circuit. The workers were already in the middle of a few more.
        assertThat(AI.calls("/generate").size()).isBetween(4, 8);
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.PAUSED);
        mockMvc.perform(get("/api/status")).andExpect(jsonPath("$.aiText").value("PAUSED"));
        assertThat(jdbc.queryForObject("select count(*) from cards where failed_attempts = 0", Long.class))
                .as("cards that were not tried are not blamed").isGreaterThanOrEqualTo(22);

        AI.aiDown = false;
        waitFor("PENDING_REVIEW", 30);
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.OK);
        assertThat(jdbc.queryForObject("select count(*) from cards where meaning is null", Long.class)).isZero();
    }

    @Test
    void refusedWordIsNotTriedAgainAndDoesNotOpenTheCircuit() throws Exception {
        AI.refuse = true;
        submit("Wort1", "Wort2", "Wort3", "Wort4", "Wort5", "Wort6");
        waitFor("FAILED", 6);
        assertThat(jdbc.queryForObject("select count(*) from cards where next_retry_at is not null", Long.class)).isZero();
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.OK);
    }

    @Test
    void brokenVoiceDoesNotStopTheText() throws Exception {
        AI.audioDown = true;
        submit(IntStream.range(0, 10).mapToObj(i -> "Wort" + i).toArray(String[]::new));
        waitFor("PENDING_REVIEW", 10);
        assertThat(circuits.aiAudioState()).isNotEqualTo(CircuitState.OK);
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.OK);
        assertThat(AI.calls("/generate")).hasSize(10);
        assertThat(jdbc.queryForObject("select count(*) from cards where problem = 'NO_AUDIO'", Long.class))
                .isEqualTo(10);
    }

    /** The row is locked exactly while the workers look for it. */
    @Test
    void cardThatTheWorkersMissedIsFoundLater() throws Exception {
        long batch = submit("Haus");
        waitFor("PENDING_REVIEW", 1);
        jdbc.update("""
                insert into cards (user_id, deck_id, batch_id, word, normalized_word, status)
                select user_id, deck_id, id, 'Hund', 'Hund', 'NEW' from batches where id = ?""", batch);
        waitFor("PENDING_REVIEW", 2);
    }

    @RepeatedTest(15)
    void manualAndAutomaticRetryAtTheSameMomentMakeTheCardOnce() throws Exception {
        AI.aiDown = true;
        submit("Haus");
        waitFor("FAILED", 1);
        AI.reset();
        jdbc.update("update cards set next_retry_at = now()");
        Long id = jdbc.queryForObject("select id from cards", Long.class);
        int answer = mockMvc.perform(post("/api/cards/{id}/retry", id)).andReturn().getResponse().getStatus();

        assertThat(answer).isIn(200, 409);
        waitFor("PENDING_REVIEW", 1);
        assertThat(AI.calls("/generate")).hasSize(1);
    }

    private long submit(String... words) throws Exception {
        String json = mockMvc.perform(post("/api/batches").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deckId\": " + deckId + ", \"words\": [\"" + String.join("\", \"", words) + "\"]}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return JsonPath.<Integer>read(json, "$.id");
    }

    private void waitFor(String status, long cards) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10)).until(() -> jdbc.queryForObject(
                "select count(*) from cards where status = ?", Long.class, status) == cards);
    }
}
