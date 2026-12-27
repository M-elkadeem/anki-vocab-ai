package com.ankivocab.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Asks Spring for the list of all endpoints and attacks every one of them. A new endpoint is checked
 * automatically, also if nobody thinks of a test for it.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AccessTest {

    private static final Set<String> OPEN = Set.of("POST /api/auth/register", "POST /api/auth/login",
            "GET /api/audio/{token}");

    /** The valid bodies, because an invalid one would be refused before anybody looks at the owner. */
    private static final Map<String, String> BODIES = Map.of(
            "PATCH /api/cards/{id}", "{\"version\": 0, \"meaning\": \"stolen\"}",
            "POST /api/cards/{id}/ask-ai", "{\"request\": \"shorter\"}",
            "PUT /api/decks/{deckId}/anki-deck", "{\"ankiDeck\": \"Test\", \"createNew\": true}");

    @Autowired private WebApplicationContext context;
    @Autowired private RequestMappingHandlerMapping requestMappingHandlerMapping;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwtService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, audio_clips cascade");
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void everyEndpointNeedsAToken() throws Exception {
        assertThat(endpoints()).containsAll(OPEN).hasSizeGreaterThan(25);
        Map<String, Integer> notProtected = new TreeMap<>();
        for (String endpoint : endpoints()) {
            int status = call(endpoint, null, 1);
            if (!OPEN.contains(endpoint) && status != 401) {
                notProtected.put(endpoint, status);
            }
        }
        assertThat(notProtected).isEmpty();
    }

    /** 404 and not 403, so that Ben does not even learn that the number exists. */
    @Test
    void everyEndpointWithANumberHidesTheDataOfOthers() throws Exception {
        User anna = users.save(new User("anna@example.com", "hash"));
        String ben = jwtService.createToken(users.save(new User("ben@example.com", "hash")));
        List<String> withNumber = endpoints().stream()
                .filter(endpoint -> endpoint.contains("{") && !OPEN.contains(endpoint)).toList();
        assertThat(withNumber).hasSizeGreaterThan(14);

        Map<String, Integer> notHidden = new TreeMap<>();
        for (String status : List.of("PENDING_REVIEW", "APPROVED", "FAILED")) {
            jdbc.execute("truncate decks cascade");
            // The deck, the batch and the card all have the same number.
            jdbc.update("""
                    insert into decks (id, user_id, name, learning_language, meaning_language, level, anki_deck)
                    values (500, ?, 'Lektion 7', 'de', 'en', 'A1', 'Default')""", anna.getId());
            jdbc.update("insert into batches (id, user_id, deck_id) values (500, ?, 500)", anna.getId());
            jdbc.update("""
                    insert into cards (id, user_id, deck_id, batch_id, word, normalized_word, meaning, example_sentence,
                                       status)
                    values (500, ?, 500, 500, 'Haus', 'Haus', 'house', 'Das Haus.', ?)""", anna.getId(), status);
            for (String endpoint : withNumber) {
                int answer = call(endpoint, ben, 500);
                if (answer != 404) {
                    notHidden.put(endpoint + " " + status, answer);
                }
            }
            assertThat(jdbc.queryForMap("select status, meaning, version from cards"))
                    .isEqualTo(Map.of("status", status, "meaning", "house", "version", 0L));
        }
        assertThat(notHidden).isEmpty();
    }

    private int call(String endpoint, String token, long number) throws Exception {
        String[] parts = endpoint.split(" ");
        var request = request(HttpMethod.valueOf(parts[0]), parts[1].replaceAll("\\{[^}]+}", String.valueOf(number)))
                .contentType(MediaType.APPLICATION_JSON).content(BODIES.getOrDefault(endpoint, "{}"));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }

    /** For example "POST /api/cards/{id}/approve". */
    private Set<String> endpoints() {
        return requestMappingHandlerMapping.getHandlerMethods().keySet().stream()
                .flatMap(info -> info.getPatternValues().stream().filter(path -> path.startsWith("/api/"))
                        .flatMap(path -> methods(info).stream().map(method -> method + " " + path)))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> methods(RequestMappingInfo info) {
        return info.getMethodsCondition().getMethods().stream().map(Enum::name).collect(Collectors.toSet());
    }
}
