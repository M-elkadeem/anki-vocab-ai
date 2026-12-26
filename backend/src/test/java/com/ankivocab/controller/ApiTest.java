package com.ankivocab.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import java.util.Collections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Sends HTTP requests through the whole application, down to a real PostgreSQL. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApiTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwtService;

    private MockMvc mockMvc;

    /** Starts with empty tables and one user, whose token is sent with every request. */
    @BeforeEach
    void logIn() {
        jdbc.execute("truncate users cascade");
        String token = jwtService.createToken(users.save(new User("anna@example.com", "hash")));
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .build();
    }

    // ---------- collections and decks ----------

    @Test
    void createsAndListsCollections() throws Exception {
        createCollection("Travel");
        createCollection("German book A1");

        mockMvc.perform(get("/api/collections"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains("German book A1", "Travel")));
    }

    @Test
    void sameCollectionNameTwiceIsAConflict() throws Exception {
        createCollection("Travel");

        send(post("/api/collections"), "{\"name\": \" Travel \"}")
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("You already have a collection with this name"));
    }

    @Test
    void createsDecksWithAndWithoutACollection() throws Exception {
        long collectionId = createCollection("German book A1");
        send(post("/api/decks"), deckJson("Lektion 7", collectionId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.collectionId").value(collectionId))
                .andExpect(jsonPath("$.learningLanguage").value("de"))
                .andExpect(jsonPath("$.meaningLanguage").value("en"))
                .andExpect(jsonPath("$.level").value("A1"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());
        createDeck("Loose words");

        mockMvc.perform(get("/api/decks"))
                .andExpect(jsonPath("$[*].name", contains("Lektion 7", "Loose words")))
                .andExpect(jsonPath("$[1].collectionId").isEmpty());
    }

    @Test
    void sameDeckNameTwiceInACollectionIsAConflict() throws Exception {
        long collectionId = createCollection("German book A1");
        send(post("/api/decks"), deckJson("Lektion 7", collectionId)).andExpect(status().isCreated());

        send(post("/api/decks"), deckJson("Lektion 7", collectionId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("This collection already has a deck with this name"));
    }

    @Test
    void deckInAMissingCollectionIsNotFound() throws Exception {
        send(post("/api/decks"), deckJson("Lektion 7", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Collection 999999 was not found"));
    }

    // ---------- batches ----------

    @Test
    void batchCreatesNewCardsAndMergesRepeatedWords() throws Exception {
        long deckId = createDeck("Lektion 7");

        ResultActions created = send(post("/api/batches"), batchJson(deckId, "Haus", " Haus ", "Hund"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.createdCards").value(2))
                .andExpect(jsonPath("$.skippedWords", hasSize(0)));
        long batchId = id(created);
        created.andExpect(header().string("Location", endsWith("/api/batches/" + batchId)));

        mockMvc.perform(get("/api/batches/{id}", batchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deckId").value(deckId))
                .andExpect(jsonPath("$.totalCards").value(2))
                .andExpect(jsonPath("$.cardsPerStatus.NEW").value(2))
                .andExpect(jsonPath("$.cardsPerStatus.PUSHED").value(0));
        assertThat(jdbc.queryForObject(
                "select count(*) from card_status_history where old_status is null and new_status = 'NEW'",
                Long.class)).isEqualTo(2);
    }

    @Test
    void wordsThatTheDeckAlreadyHasAreSkipped() throws Exception {
        long deckId = createDeck("Lektion 7");
        createBatch(deckId, "Haus");

        send(post("/api/batches"), batchJson(deckId, "Haus", "Hund"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.createdCards").value(1))
                .andExpect(jsonPath("$.skippedWords", contains("Haus")));
    }

    @Test
    void batchForAMissingDeckIsNotFound() throws Exception {
        send(post("/api/batches"), batchJson(999_999, "Haus")).andExpect(status().isNotFound());
    }

    @Test
    void batchWithMoreThan100WordsIsRejected() throws Exception {
        long deckId = createDeck("Lektion 7");
        String[] words = Collections.nCopies(101, "Haus").toArray(String[]::new);

        send(post("/api/batches"), batchJson(deckId, words))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("words"));
    }

    // ---------- cards ----------

    @Test
    void listsCardsWithFiltersAndPages() throws Exception {
        long first = createDeck("Lektion 7");
        long second = createDeck("Lektion 8");
        createBatch(first, "Apfel", "Brot", "Hund");
        createBatch(second, "Katze");
        jdbc.update("update cards set status = 'APPROVED' where word = 'Hund'");

        mockMvc.perform(get("/api/cards").param("size", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].word", contains("Katze", "Hund", "Brot")))
                .andExpect(jsonPath("$.totalItems").value(4))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get("/api/cards").param("size", "3").param("page", "1"))
                .andExpect(jsonPath("$.items[*].word", contains("Apfel")));
        mockMvc.perform(get("/api/cards").param("status", "NEW").param("deckId", String.valueOf(first)))
                .andExpect(jsonPath("$.items[*].word", containsInAnyOrder("Apfel", "Brot")));
    }

    @Test
    void editChangesOnlyTheGivenFieldsAndRaisesTheVersion() throws Exception {
        long cardId = createCard("Haus");
        jdbc.update("update cards set status = 'PENDING_REVIEW'");
        edit(cardId, "{\"version\": 0, \"meaning\": \" house \", \"exampleSentence\": \"Das Haus ist groß.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meaning").value("house"))
                .andExpect(jsonPath("$.version").value(1));

        edit(cardId, "{\"version\": 1, \"meaning\": \"\", \"notes\": \"das Haus, die Häuser\"}")
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/cards/{id}", cardId))
                .andExpect(jsonPath("$.meaning").isEmpty())
                .andExpect(jsonPath("$.exampleSentence").value("Das Haus ist groß."))
                .andExpect(jsonPath("$.notes").value("das Haus, die Häuser"))
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"));
    }

    @Test
    void editBasedOnAnOldVersionIsAConflict() throws Exception {
        long cardId = createCard("Haus");
        jdbc.update("update cards set status = 'PENDING_REVIEW'");
        edit(cardId, "{\"version\": 0, \"meaning\": \"house\"}").andExpect(status().isOk());

        edit(cardId, "{\"version\": 0, \"meaning\": \"home\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("changed in the meantime")));
        mockMvc.perform(get("/api/cards/{id}", cardId)).andExpect(jsonPath("$.meaning").value("house"));
    }

    @ParameterizedTest
    @CsvSource({"NEW,409", "GENERATING,409", "GENERATED,409", "PENDING_REVIEW,200",
            "APPROVED,409", "PUSHED,409", "REJECTED,409", "FAILED,200"})
    void cardCanOnlyBeEditedBeforeTheDecision(String cardStatus, int expected) throws Exception {
        long cardId = createCard("Haus");
        jdbc.update("update cards set status = ? where id = ?", cardStatus, cardId);

        edit(cardId, "{\"version\": 0, \"meaning\": \"house\"}").andExpect(status().is(expected));
    }

    // ---------- errors ----------

    @Test
    void invalidFieldsAreAllListed() throws Exception {
        send(post("/api/decks"), """
                {"name": "  ", "learningLanguage": "German", "level": "A1"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[*].field",
                        containsInAnyOrder("name", "learningLanguage", "meaningLanguage")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\\u00a0", "a\\u0000b"})
    void wordsWithoutUsableTextAreRejected(String word) throws Exception {
        long deckId = createDeck("Lektion 7");

        send(post("/api/batches"), batchJson(deckId, "Haus", word))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("words[1]")));
    }

    @Test
    void unknownLevelIsNamedInTheError() throws Exception {
        send(post("/api/decks"), deckJson("Lektion 7", null).replace("A1", "Z9"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("The value of 'level' is not valid"));
    }

    @Test
    void brokenJsonIsABadRequest() throws Exception {
        send(post("/api/decks"), "{\"name\": ")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @ParameterizedTest
    @CsvSource({"size,0", "size,101", "page,-1", "status,LOST", "deckId,abc"})
    void invalidQueryParametersAreBadRequests(String name, String value) throws Exception {
        mockMvc.perform(get("/api/cards").param(name, value))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void unknownPathIsAProblemDetailToo() throws Exception {
        mockMvc.perform(get("/api/nothing"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    // ---------- ownership ----------

    @Test
    void dataOfAnotherUserLooksLikeItDoesNotExist() throws Exception {
        Long other = jdbc.queryForObject(
                "insert into users (email, password_hash) values ('other@example.com', '!') returning id", Long.class);
        Long collection = jdbc.queryForObject(
                "insert into collections (user_id, name) values (?, 'Private') returning id", Long.class, other);
        Long deck = jdbc.queryForObject("""
                insert into decks (user_id, collection_id, name, learning_language, meaning_language, level)
                values (?, ?, 'Private', 'de', 'en', 'A1') returning id""", Long.class, other, collection);
        Long batch = jdbc.queryForObject(
                "insert into batches (user_id, deck_id) values (?, ?) returning id", Long.class, other, deck);
        Long card = jdbc.queryForObject("""
                insert into cards (user_id, deck_id, batch_id, word, normalized_word, status)
                values (?, ?, ?, 'Geheim', 'Geheim', 'NEW') returning id""", Long.class, other, deck, batch);

        mockMvc.perform(get("/api/collections")).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get("/api/decks")).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get("/api/cards")).andExpect(jsonPath("$.totalItems").value(0));
        mockMvc.perform(get("/api/cards").param("deckId", deck.toString()))
                .andExpect(jsonPath("$.totalItems").value(0));
        mockMvc.perform(get("/api/batches/{id}", batch)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/cards/{id}", card)).andExpect(status().isNotFound());
        edit(card, "{\"version\": 0, \"meaning\": \"x\"}").andExpect(status().isNotFound());
        send(post("/api/decks"), deckJson("Mine", collection)).andExpect(status().isNotFound());
        send(post("/api/batches"), batchJson(deck, "Haus")).andExpect(status().isNotFound());
    }

    // ---------- documentation ----------

    @Test
    void swaggerIsAvailable() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Anki Vocab API"))
                .andExpect(jsonPath("$.paths['/api/batches'].post.responses['202']").exists())
                .andExpect(jsonPath("$.components.schemas.CreateBatchRequest.properties.words.example",
                        contains("Haus", "Hund", "Brot")))
                .andExpect(jsonPath("$.paths['/api/cards/{id}'].patch").exists());
        mockMvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    // ---------- helpers ----------

    private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions edit(long cardId, String json) throws Exception {
        return send(patch("/api/cards/{id}", cardId), json);
    }

    private static long id(ResultActions result) throws Exception {
        Number id = JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }

    private long createCollection(String name) throws Exception {
        return id(send(post("/api/collections"), "{\"name\": \"" + name + "\"}").andExpect(status().isCreated()));
    }

    private long createDeck(String name) throws Exception {
        return id(send(post("/api/decks"), deckJson(name, null)).andExpect(status().isCreated()));
    }

    private long createBatch(long deckId, String... words) throws Exception {
        return id(send(post("/api/batches"), batchJson(deckId, words)).andExpect(status().isAccepted()));
    }

    private long createCard(String word) throws Exception {
        createBatch(createDeck("Deck for " + word), word);
        return jdbc.queryForObject("select id from cards where word = ?", Long.class, word);
    }

    private static String deckJson(String name, Long collectionId) {
        return """
                {"name": "%s", "collectionId": %s, "learningLanguage": "de", "meaningLanguage": "en", "level": "A1"}
                """.formatted(name, collectionId);
    }

    private static String batchJson(long deckId, String... words) {
        return "{\"deckId\": " + deckId + ", \"words\": [\"" + String.join("\", \"", words) + "\"]}";
    }
}
