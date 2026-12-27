package com.ankivocab.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ankivocab.FakeAnki;
import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.client.Circuits;
import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.security.JwtService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Many requests start at exactly the same moment. Each test runs ten times, because luck plays a part. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ConcurrencyTest {

    private static final FakeAnki ANKI = new FakeAnki();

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
        User user = users.save(new User("anna@example.com", "hash"));
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.createToken(user)))
                .build();
        deckId = jdbc.queryForObject("""
                insert into decks (user_id, name, learning_language, meaning_language, level, anki_deck)
                values (?, 'Lektion 7', 'de', 'en', 'A1', 'Default') returning id""", Long.class, user.getId());
    }

    /** The button for the deck, the button for the card and the sync script, twelve at once. */
    @RepeatedTest(10)
    void cardReachesAnkiExactlyOnceOnEveryWay() throws Exception {
        long haus = card("Haus", "APPROVED");
        Callable<Integer> deck = () -> status(post("/api/decks/{id}/send-to-anki", deckId));
        Callable<Integer> card = () -> status(post("/api/cards/{id}/send-to-anki", haus));

        List<Integer> answers = atOnce(mix(deck, card, 6));

        assertThat(ANKI.notes).hasSize(1);
        assertThat(answers).containsOnly(200);
        assertThat(jdbc.queryForObject("select anki_note_id from cards", Long.class))
                .isEqualTo(ANKI.notes.getFirst().id());
        assertThat(historyOf(haus)).containsExactly("PUSHED");
    }

    @RepeatedTest(10)
    void sameWordInParallelBatchesBecomesOneCard() throws Exception {
        List<Callable<Integer>> batches = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            // Also in the other order, because two transactions could block each other then.
            String words = (i % 2 == 0 ? "\"Haus\", \"Hund\"" : "\"Hund\", \"Haus\"") + ", \"Wort" + (char) ('a' + i) + "\"";
            batches.add(() -> status(json(post("/api/batches"), "{\"deckId\": " + deckId + ", \"words\": [" + words + "]}")));
        }
        // Nobody loses a batch because somebody else had the same word a moment earlier.
        assertThat(atOnce(batches)).containsOnly(202);
        assertThat(jdbc.queryForList("select word from cards order by word", String.class)).containsExactlyInAnyOrder(
                "Haus", "Hund", "Worta", "Wortb", "Wortc", "Wortd", "Worte", "Wortf");
    }

    @RepeatedTest(10)
    void onlyOneDecisionCounts() throws Exception {
        long haus = card("Haus", "PENDING_REVIEW");
        List<Integer> answers = atOnce(mix(() -> status(post("/api/cards/{id}/approve", haus)),
                () -> status(post("/api/cards/{id}/reject", haus)), 6));

        assertThat(Collections.frequency(answers, 200)).isEqualTo(1);
        assertThat(Collections.frequency(answers, 409)).isEqualTo(11);
        assertThat(historyOf(haus)).containsExactly(
                jdbc.queryForObject("select status from cards", String.class));
    }

    @RepeatedTest(10)
    void editsNeverOverwriteEachOtherSilently() throws Exception {
        long haus = card("Haus", "PENDING_REVIEW");
        List<Callable<Integer>> edits = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String body = "{\"version\": 0, \"meaning\": \"meaning " + i + "\"}";
            edits.add(() -> status(json(patch("/api/cards/{id}", haus), body)));
        }
        List<Integer> answers = atOnce(edits);

        assertThat(Collections.frequency(answers, 200)).isEqualTo(1);
        assertThat(Collections.frequency(answers, 409)).isEqualTo(7);
        assertThat(jdbc.queryForObject("select meaning from cards", String.class))
                .isEqualTo("meaning " + answers.indexOf(200));
    }

    /** Whoever comes too late must not send a card that was taken back. */
    @RepeatedTest(10)
    void takingBackAnApprovalAndSendingDoNotMix() throws Exception {
        long haus = card("Haus", "APPROVED");
        atOnce(mix(() -> status(post("/api/cards/{id}/reopen", haus)),
                () -> status(post("/api/cards/{id}/send-to-anki", haus)), 3));

        String status = jdbc.queryForObject("select status from cards", String.class);
        Long note = jdbc.queryForObject("select anki_note_id from cards", Long.class);
        if (status.equals("PUSHED")) {
            assertThat(note).isEqualTo(ANKI.notes.getFirst().id());
        } else {
            assertThat(status).isEqualTo("PENDING_REVIEW");
            assertThat(note).isNull();
        }
        assertThat(ANKI.notes).hasSizeLessThanOrEqualTo(1);
    }

    @RepeatedTest(5)
    void oneEmailIsOneAccount() throws Exception {
        String body = "{\"email\": \"ben@example.com\", \"password\": \"correct-horse-battery\"}";
        List<Integer> answers = atOnce(Collections.nCopies(6, () -> status(json(post("/api/auth/register"), body))));
        assertThat(Collections.frequency(answers, 201)).isEqualTo(1);
        assertThat(Collections.frequency(answers, 409)).isEqualTo(5);
    }

    // ---------- helpers ----------

    /** The barrier holds all threads until the last one is ready. */
    private static List<Integer> atOnce(List<Callable<Integer>> requests) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(requests.size());
        List<Integer> answers = new ArrayList<>();
        try (ExecutorService threads = Executors.newFixedThreadPool(requests.size())) {
            List<Callable<Integer>> together = requests.stream().<Callable<Integer>>map(request -> () -> {
                barrier.await();
                return request.call();
            }).toList();
            for (Future<Integer> answer : threads.invokeAll(together)) {
                answers.add(answer.get());
            }
        }
        return answers;
    }

    private static List<Callable<Integer>> mix(Callable<Integer> one, Callable<Integer> other, int timesEach) {
        List<Callable<Integer>> all = new ArrayList<>(Collections.nCopies(timesEach, one));
        all.addAll(Collections.nCopies(timesEach, other));
        Collections.shuffle(all);
        return all;
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long card(String word, String status) {
        return jdbc.queryForObject("""
                with b as (insert into batches (user_id, deck_id) select user_id, id from decks returning id, user_id, deck_id)
                insert into cards (user_id, deck_id, batch_id, word, normalized_word, meaning, example_sentence, status)
                select user_id, deck_id, id, ?, ?, 'house', 'Das Haus.', ? from b returning id""",
                Long.class, word, word, status);
    }

    private List<String> historyOf(long card) {
        return jdbc.queryForList("select new_status from card_status_history where card_id = ? order by id",
                String.class, card);
    }
}
