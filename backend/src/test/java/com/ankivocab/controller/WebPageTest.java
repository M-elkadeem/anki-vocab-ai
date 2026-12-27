package com.ankivocab.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.security.JwtService;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The files of the web page, and what the API offers only for the page. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WebPageTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwtService;

    private MockMvc notLoggedIn;
    private MockMvc mockMvc;
    private long deckId;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, audio_clips cascade");
        User user = users.save(new User("anna@example.com", "hash"));
        notLoggedIn = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.createToken(user)))
                .build();
        deckId = deck(user.getId());
    }

    // ---------- the files ----------

    @ParameterizedTest
    @ValueSource(strings = {"/index.html", "/app.js", "/style.css", "/icon.svg"})
    void pageOpensWithoutALogin(String file) throws Exception {
        notLoggedIn.perform(get(file)).andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")));
        notLoggedIn.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("index.html"));
    }

    /** The browser would refuse them because of the Content-Security-Policy. */
    @Test
    void pageHasNoProgramInsideTheHtml() throws Exception {
        String html = notLoggedIn.perform(get("/index.html")).andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContainPattern("<script(?![^>]*src=)").doesNotContainPattern("\\son[a-z]+=")
                .doesNotContain("http://", "https://");
    }

    // ---------- the whole deck at once ----------

    @Test
    void approvesTheCardsOnTheScreenAndThenTheRest() throws Exception {
        long haus = card(deckId, "Haus", "PENDING_REVIEW");
        long hund = card(deckId, "Hund", "PENDING_REVIEW");
        long failed = card(deckId, "Maus", "FAILED");
        long elsewhere = card(deck(jdbc.queryForObject("select id from users", Long.class)), "Haus", "PENDING_REVIEW");

        approveAll("{\"cardIds\": [" + haus + ", " + elsewhere + "]}").andExpect(jsonPath("$.approved").value(1))
                .andExpect(jsonPath("$.leftOut").isEmpty());
        assertThat(statusOf(haus)).isEqualTo("APPROVED");
        assertThat(statusOf(hund)).isEqualTo("PENDING_REVIEW");
        assertThat(statusOf(elsewhere)).isEqualTo("PENDING_REVIEW");

        mockMvc.perform(post("/api/decks/{id}/approve-all", deckId)).andExpect(jsonPath("$.approved").value(1))
                .andExpect(jsonPath("$.leftOut[*].word", contains("Maus")));
        assertThat(statusOf(hund)).isEqualTo("APPROVED");

        mockMvc.perform(post("/api/decks/{id}/retry-all", deckId)).andExpect(jsonPath("$.retried").value(1));
        assertThat(statusOf(failed)).isEqualTo("NEW");
        approveAll("{\"cardIds\": [null]}").andExpect(status().isBadRequest());
    }

    @Test
    void severalStatusesInOneRequest() throws Exception {
        card(deckId, "Haus", "PENDING_REVIEW");
        card(deckId, "Hund", "FAILED");
        card(deckId, "Maus", "REJECTED");
        mockMvc.perform(get("/api/cards?status=PENDING_REVIEW,FAILED"))
                .andExpect(jsonPath("$.items[*].word", contains("Hund", "Haus")));
        mockMvc.perform(get("/api/cards?status=REJECTED")).andExpect(jsonPath("$.totalItems").value(1));
        mockMvc.perform(get("/api/cards")).andExpect(jsonPath("$.totalItems").value(3));
        mockMvc.perform(get("/api/cards?status=NONSENSE")).andExpect(status().isBadRequest());
    }

    @Test
    void cardSaysWhetherAChangeCanBeUndone() throws Exception {
        long haus = card(deckId, "Haus", "PENDING_REVIEW");
        card(deckId, "Hund", "PENDING_REVIEW");
        jdbc.update("update cards set word_audio_id = null");
        // The meaning only. The sentence would need the AI service, which these tests do not have.
        mockMvc.perform(patch("/api/cards/{id}", haus).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\": 0, \"meaning\": \"home\"}"))
                .andExpect(jsonPath("$.canUndo").value(true));
        mockMvc.perform(get("/api/cards")).andExpect(jsonPath("$.items[*].canUndo", contains(false, true)));
        mockMvc.perform(post("/api/cards/{id}/approve", haus)).andExpect(status().isOk())
                .andExpect(jsonPath("$.canUndo").value(false));
        mockMvc.perform(post("/api/cards/{id}/reopen", haus)).andExpect(jsonPath("$.canUndo").value(true));
        mockMvc.perform(post("/api/cards/{id}/undo", haus)).andExpect(jsonPath("$.canUndo").value(false));
    }

    // ---------- helpers ----------

    private ResultActions approveAll(String body) throws Exception {
        return mockMvc.perform(post("/api/decks/{id}/approve-all", deckId)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long deck(Long userId) {
        return jdbc.queryForObject("""
                insert into decks (user_id, name, learning_language, meaning_language, level)
                values (?, 'Lektion 7', 'de', 'en', 'A1') returning id""", Long.class, userId);
    }

    private long card(long deck, String word, String status) {
        return jdbc.queryForObject("""
                with b as (insert into batches (user_id, deck_id) select user_id, id from decks where id = ?
                           returning id, user_id, deck_id)
                insert into cards (user_id, deck_id, batch_id, word, normalized_word, meaning, example_sentence, status)
                select user_id, deck_id, id, ?, ?, 'house', 'Das Haus.', ? from b returning id""",
                Long.class, deck, word, word, status);
    }

    private String statusOf(long card) {
        return jdbc.queryForObject("select status from cards where id = ?", String.class, card);
    }
}
