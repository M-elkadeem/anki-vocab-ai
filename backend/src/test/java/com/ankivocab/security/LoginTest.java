package com.ankivocab.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ankivocab.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class LoginTest {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtProperties properties;

    @BeforeEach
    void emptyTheTables() {
        jdbc.execute("truncate users cascade");
    }

    // ---------- register ----------

    @Test
    void registerStoresOnlyAHashAndNeverReturnsIt() throws Exception {
        String body = register("Anna@Example.com", PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("anna@example.com"))
                .andReturn().getResponse().getContentAsString();

        String hash = jdbc.queryForObject("select password_hash from users", String.class);
        assertThat(hash).startsWith("$2").doesNotContain(PASSWORD);
        assertThat(body).doesNotContain(PASSWORD).doesNotContain(hash);
    }

    @Test
    void sameEmailInOtherCaseIsAConflict() throws Exception {
        register("anna@example.com", PASSWORD).andExpect(status().isCreated());

        register("ANNA@example.com", "another-password")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("An account with this email already exists"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "anna", "anna@", "an na@example.com", "\u00fcnna@example.com"})
    void invalidEmailIsRejected(String email) throws Exception {
        register(email, PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    @Test
    void passwordNeeds8CharactersAndAtMost72Bytes() throws Exception {
        register("a@example.com", "1234567").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", contains("password")));
        register("b@example.com", "12345678").andExpect(status().isCreated());
        register("c@example.com", "x".repeat(72)).andExpect(status().isCreated());
        register("d@example.com", "x".repeat(73)).andExpect(status().isBadRequest());
        // 37 characters, but 74 bytes
        register("e@example.com", "\u00e4".repeat(37)).andExpect(status().isBadRequest());
    }

    // ---------- login ----------

    @Test
    void tokenFromLoginWorksFor30Days() throws Exception {
        register("anna@example.com", PASSWORD);

        login("Anna@Example.com", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(30 * 24 * 3600))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenOf("anna@example.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("anna@example.com"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    @Test
    void unknownEmailAndWrongPasswordGiveTheSameAnswer() throws Exception {
        register("anna@example.com", PASSWORD);

        String wrongPassword = login("anna@example.com", "wrong-password")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Email or password is incorrect"))
                .andReturn().getResponse().getContentAsString();
        String unknownEmail = login("nobody@example.com", PASSWORD)
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        assertThat(unknownEmail).isEqualTo(wrongPassword);
    }

    @Test
    void textAfterThe72ndByteIsNotIgnored() throws Exception {
        register("anna@example.com", "x".repeat(72));

        login("anna@example.com", "x".repeat(72)).andExpect(status().isOk());
        login("anna@example.com", "x".repeat(72) + "extra").andExpect(status().isUnauthorized());
    }

    @Test
    void theOldTestUserCannotLogIn() throws Exception {
        jdbc.update("insert into users (email, password_hash) values ('test@example.com', '!')");

        login("test@example.com", "!").andExpect(status().isUnauthorized());
        login("test@example.com", "").andExpect(status().isUnauthorized());
    }

    // ---------- requests without a valid token ----------

    @ParameterizedTest
    @CsvSource({"GET,/api/auth/me", "GET,/api/collections", "POST,/api/collections", "GET,/api/decks",
            "POST,/api/decks", "POST,/api/batches", "GET,/api/batches/1", "GET,/api/cards", "GET,/api/cards/1",
            "PATCH,/api/cards/1", "GET,/api/cards/1/history", "POST,/api/cards/1/approve", "POST,/api/cards/1/ask-ai",
            "POST,/api/batches/1/approve-all", "GET,/api/anki/decks", "GET,/api/status", "POST,/api/sync/plan",
            "POST,/api/sync/result", "POST,/api/anki/import",
            "PUT,/api/decks/1/anki-deck", "POST,/api/decks/1/send-to-anki", "POST,/api/cards/1/send-to-anki",
            "GET,/actuator/env", "GET,/api/nothing"})
    void everythingElseNeedsAToken(String method, String path) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), path))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Log in and send a valid token"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/v3/api-docs", "/swagger-ui/index.html"})
    void healthAndDocumentationAreOpen(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isOk());
    }

    @Test
    void forgedOrExpiredTokensAreRejected() throws Exception {
        long id = JsonPath.<Integer>read(register("anna@example.com", PASSWORD)
                .andReturn().getResponse().getContentAsString(), "$.id");
        byte[] key = properties.key().getEncoded();
        byte[] otherKey = "another-key-another-key-another-key".getBytes();
        Instant later = Instant.now().plus(Duration.ofHours(1));

        me(signed(id, JwtService.ISSUER, later, key)).andExpect(status().isOk());
        me(signed(id, JwtService.ISSUER, later, otherKey)).andExpect(status().isUnauthorized());
        me(signed(id, "someone-else", later, key)).andExpect(status().isUnauthorized());
        me(signed(id, JwtService.ISSUER, Instant.now().minus(Duration.ofMinutes(5)), key))
                .andExpect(status().isUnauthorized());
        me(new PlainJWT(claims(id, JwtService.ISSUER, later)).serialize()).andExpect(status().isUnauthorized());
        me("not-a-token").andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void tokenOfADeletedAccountIsRejected() throws Exception {
        register("anna@example.com", PASSWORD);
        String token = tokenOf("anna@example.com");
        jdbc.update("delete from users");

        me(token).andExpect(status().isUnauthorized());
    }

    // ---------- two users ----------

    @Test
    void userBCannotSeeOrChangeTheDataOfUserA() throws Exception {
        register("anna@example.com", PASSWORD);
        register("ben@example.com", PASSWORD);
        String anna = tokenOf("anna@example.com");
        String ben = tokenOf("ben@example.com");

        long collection = create(anna, "/api/collections", "{\"name\": \"German book A1\"}");
        long deck = create(anna, "/api/decks", deckJson(collection));
        long batch = create(anna, "/api/batches", batchJson(deck));
        long card = jdbc.queryForObject("select id from cards", Long.class);
        as(anna, get("/api/cards/{id}", card)).andExpect(status().isOk());

        as(ben, get("/api/collections")).andExpect(jsonPath("$", hasSize(0)));
        as(ben, get("/api/decks")).andExpect(jsonPath("$", hasSize(0)));
        as(ben, get("/api/cards")).andExpect(jsonPath("$.totalItems").value(0));
        as(ben, get("/api/cards/{id}", card)).andExpect(status().isNotFound());
        as(ben, get("/api/batches/{id}", batch)).andExpect(status().isNotFound());
        as(ben, json(patch("/api/cards/{id}", card), "{\"version\": 0, \"meaning\": \"x\"}"))
                .andExpect(status().isNotFound());
        as(ben, json(post("/api/decks"), deckJson(collection))).andExpect(status().isNotFound());
        as(ben, json(post("/api/batches"), batchJson(deck))).andExpect(status().isNotFound());

        // Names are per user, so Ben may use the same ones.
        create(ben, "/api/collections", "{\"name\": \"German book A1\"}");
    }

    // ---------- configuration ----------

    @ParameterizedTest
    @ValueSource(strings = {"change-me", "", "dG9vLXNob3J0", "${JWT_SECRET}"})
    void weakOrMissingKeyStopsTheApplication(String secret) {
        assertThatThrownBy(() -> new JwtProperties(secret, Duration.ofDays(30), Duration.ofHours(1)).key())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void secretsDoNotAppearInText() {
        assertThat(properties.toString()).doesNotContain(properties.secret());
        assertThat(new com.ankivocab.dto.LoginRequest("a@b.c", PASSWORD).toString()).doesNotContain(PASSWORD);
        assertThat(new com.ankivocab.dto.RegisterRequest("a@b.c", PASSWORD).toString()).doesNotContain(PASSWORD);
    }

    // ---------- helpers ----------

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String credentials(String email, String password) {
        return "{\"email\": \"" + email + "\", \"password\": \"" + password + "\"}";
    }

    private ResultActions register(String email, String password) throws Exception {
        return mockMvc.perform(json(post("/api/auth/register"), credentials(email, password)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(json(post("/api/auth/login"), credentials(email, password)));
    }

    private String tokenOf(String email) throws Exception {
        return JsonPath.read(login(email, PASSWORD).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.accessToken");
    }

    private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private ResultActions me(String token) throws Exception {
        return as(token, get("/api/auth/me"));
    }

    private long create(String token, String path, String body) throws Exception {
        Number id = JsonPath.read(as(token, json(post(path), body)).andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }

    private static String deckJson(long collectionId) {
        return """
                {"name": "Lektion 7", "collectionId": %d, "learningLanguage": "de", "meaningLanguage": "en",
                 "level": "A1"}
                """.formatted(collectionId);
    }

    private static String batchJson(long deckId) {
        return "{\"deckId\": " + deckId + ", \"words\": [\"Haus\"]}";
    }

    private static JWTClaimsSet claims(long userId, String issuer, Instant expiresAt) {
        return new JWTClaimsSet.Builder().subject(String.valueOf(userId)).issuer(issuer)
                .expirationTime(Date.from(expiresAt)).build();
    }

    private static String signed(long userId, String issuer, Instant expiresAt, byte[] key) throws Exception {
        SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims(userId, issuer, expiresAt));
        token.sign(new MACSigner(key));
        return token.serialize();
    }
}
