package com.ankivocab.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;

import com.ankivocab.client.AiServiceClient.GeneratedCard;
import com.ankivocab.client.AiServiceClient.Languages;
import com.ankivocab.client.AiServiceClient.RevisedCard;
import com.ankivocab.entity.CardText;
import com.ankivocab.entity.LanguageLevel;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** The AI service gives every kind of bad answer. WireMock is a web server that says what a test wants. */
class AiServiceClientTest {

    private static final Languages GERMAN = new Languages("de", "en", LanguageLevel.A1);
    private static final Duration PAUSE = Duration.ofMillis(300);
    private static final String HAUS = """
            {"knownWord": true, "suggestion": null, "meaning": "house", "exampleSentence": "Das Haus ist groß.",
             "wordType": "noun", "notes": "das Haus, die Häuser", "spokenWord": "das Haus"}""";

    @RegisterExtension
    static final WireMockExtension AI = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig().dynamicPort()).build();

    private Circuits circuits;
    private AiServiceClient client;

    @BeforeEach
    void newClient() {
        client = client(AI.baseUrl(), 1000);
    }

    private AiServiceClient client(String url, int callsPerSecond) {
        circuits = new Circuits(new ResilienceProperties(4, PAUSE, PAUSE, callsPerSecond));
        return new AiServiceClient(new AiProperties(url, Duration.ofMillis(300), Duration.ofMillis(300)), circuits);
    }

    // ---------- good answers ----------

    @Test
    void sendsTheWordWithTheSettingsOfTheDeck() {
        answer("/generate", okJson(HAUS));

        GeneratedCard card = client.generate("Haus", GERMAN);

        assertThat(card).isEqualTo(new GeneratedCard(true, null, "house", "Das Haus ist groß.", "noun",
                "das Haus, die Häuser", "das Haus"));
        assertThat(card.text()).isEqualTo(new CardText("house", "Das Haus ist groß.", "noun", "das Haus, die Häuser"));
        AI.verify(postRequestedFor(urlEqualTo("/generate")).withRequestBody(equalToJson("""
                {"word": "Haus", "learningLanguage": "de", "meaningLanguage": "en", "level": "A1"}""")));
    }

    @Test
    void sendsTheWholeCardForAChange() {
        answer("/revise", okJson("""
                {"fitsCard": true, "meaning": "home", "exampleSentence": "S", "wordType": "noun", "notes": "n"}"""));

        RevisedCard revised = client.revise("Haus", new CardText("house", "Satz", "noun", "das Haus"), GERMAN, "shorter");

        assertThat(revised.fitsCard()).isTrue();
        assertThat(revised.text()).isEqualTo(new CardText("home", "S", "noun", "n"));
        AI.verify(postRequestedFor(urlEqualTo("/revise")).withRequestBody(equalToJson("""
                {"word": "Haus", "learningLanguage": "de", "meaningLanguage": "en", "level": "A1", "meaning": "house",
                 "exampleSentence": "Satz", "wordType": "noun", "notes": "das Haus", "request": "shorter"}""")));
    }

    @Test
    void returnsTheSoundUnchanged() {
        answer("/audio", aResponse().withHeader("Content-Type", "audio/mpeg").withBody(new byte[] {1, -1, 0}));

        assertThat(client.speak("das Haus", "de")).containsExactly(1, -1, 0);
        AI.verify(postRequestedFor(urlEqualTo("/audio"))
                .withRequestBody(equalToJson("{\"text\": \"das Haus\", \"language\": \"de\"}")));
    }

    // ---------- bad answers ----------

    @Test
    void explanationOfTheServiceIsPassedOn() {
        answer("/generate", problem(422, "ai_refused", false));
        assertThat(generateFails()).hasMessage("Reason of the service")
                .returns("ai_refused", AiServiceException::getCode)
                .returns(false, AiServiceException::isRetryable)
                .returns(false, AiServiceException::isPaused);

        // The service knows better than the status code.
        answer("/generate", problem(500, "ai_rejected", false));
        assertThat(generateFails().isRetryable()).isFalse();
        answer("/generate", problem(404, "x", true));
        assertThat(generateFails().isRetryable()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"400, false", "404, false", "429, true", "499, false", "500, true", "503, true"})
    void withoutAnExplanationTheStatusDecides(int status, boolean retryable) {
        for (String body : new String[] {"<html>Bad gateway</html>", "{}", ""}) {
            answer("/generate", aResponse().withStatus(status).withHeader("Content-Type", "application/json")
                    .withBody(body));
            assertThat(generateFails()).hasMessage("The AI service answered with the error " + status)
                    .returns("unknown", AiServiceException::getCode)
                    .returns(retryable, AiServiceException::isRetryable);
            circuits.reset();
        }
    }

    @ParameterizedTest
    @EnumSource(Fault.class)
    void brokenConnectionCanBeTriedAgain(Fault fault) {
        answer("/generate", aResponse().withFault(fault));
        assertThat(generateFails().isRetryable()).isTrue();
    }

    @Test
    void slowAnswerIsNotWaitedForForever() {
        answer("/generate", okJson(HAUS).withFixedDelay(5000));

        long start = System.nanoTime();
        assertThat(generateFails()).hasMessage("The AI service does not answer. Is it running?")
                .returns("unreachable", AiServiceException::getCode)
                .returns(true, AiServiceException::isRetryable);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void serviceThatIsNotRunning() {
        client = client("http://127.0.0.1:9", 1000);
        assertThat(generateFails().getCode()).isEqualTo("unreachable");
    }

    @Test
    void answerWithoutUsableContentCanBeTriedAgain() {
        answer("/generate", aResponse().withStatus(200));
        assertThat(generateFails()).hasMessage("The AI service gave an empty answer")
                .returns(true, AiServiceException::isRetryable);
        answer("/generate", okJson("{\"knownWord\": "));
        assertThat(generateFails()).hasMessage("The AI service gave an answer that cannot be used")
                .returns("bad_answer", AiServiceException::getCode)
                .returns(true, AiServiceException::isRetryable);
    }

    // ---------- circuit breaker ----------

    @Test
    void afterFourFailuresTheServiceIsLeftAloneUntilItWorksAgain() {
        answer("/generate", aResponse().withStatus(503));
        for (int i = 0; i < 4; i++) {
            assertThat(circuits.aiAcceptsCalls()).isTrue();
            assertThat(generateFails().isPaused()).isFalse();
        }
        assertThat(circuits.aiAcceptsCalls()).isFalse();
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.PAUSED);
        assertThat(generateFails()).hasMessage("The AI service failed several times, so it gets a short pause")
                .returns(true, AiServiceException::isPaused)
                .returns(true, AiServiceException::isRetryable);
        assertThat(calls("/generate")).as("the fifth call was not sent").isEqualTo(4);
        assertThat(circuits.aiAudioState()).isEqualTo(CircuitState.OK);
        assertThat(circuits.ankiState()).isEqualTo(CircuitState.OK);

        // Still broken after the pause: two test calls, and then the next pause.
        waitForTheEndOfThePause();
        assertThat(circuits.aiAcceptsCalls()).isTrue();
        generateFails();
        generateFails();
        assertThat(generateFails().isPaused()).isTrue();
        assertThat(calls("/generate")).isEqualTo(6);

        waitForTheEndOfThePause();
        answer("/generate", okJson(HAUS));
        client.generate("Haus", GERMAN);
        client.generate("Haus", GERMAN);
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.OK);
    }

    @Test
    void refusedWordsAreNotAFailureOfTheService() {
        answer("/generate", problem(422, "ai_refused", false));
        for (int i = 0; i < 20; i++) {
            assertThat(generateFails().isPaused()).isFalse();
        }
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.OK);
    }

    @Test
    void someFailuresBetweenGoodAnswersDoNotOpenTheCircuit() {
        for (int i = 0; i < 20; i++) {
            answer("/generate", i % 2 == 0 ? okJson(HAUS) : aResponse().withStatus(503));
            if (i % 2 == 0) {
                client.generate("Haus", GERMAN);
            } else {
                assertThat(generateFails().isPaused()).isFalse();
            }
        }
        assertThat(circuits.aiTextState()).isEqualTo(CircuitState.OK);
    }

    @Test
    void brokenVoiceDoesNotStopTheText() {
        answer("/audio", problem(503, "audio_unavailable", true));
        answer("/generate", okJson(HAUS));
        for (int i = 0; i < 5; i++) {
            catchThrowableOfType(AiServiceException.class, () -> client.speak("Haus", "de"));
        }
        assertThat(circuits.aiAudioState()).isEqualTo(CircuitState.PAUSED);
        assertThat(calls("/audio")).isEqualTo(4);
        assertThat(client.generate("Haus", GERMAN).knownWord()).isTrue();

        circuits.reset();
        assertThat(circuits.aiAudioState()).isEqualTo(CircuitState.OK);
    }

    @Test
    void textCallsAreSlowedDownAndNotRefused() {
        client = client(AI.baseUrl(), 2);
        answer("/generate", okJson(HAUS));

        long start = System.nanoTime();
        for (int i = 0; i < 5; i++) {
            client.generate("Haus", GERMAN);
        }
        // Two calls per second: the fifth one has to wait for the third second.
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofSeconds(1));
        assertThat(calls("/generate")).isEqualTo(5);
    }

    // ---------- helpers ----------

    private static void answer(String path, ResponseDefinitionBuilder response) {
        AI.stubFor(post(path).willReturn(response));
    }

    private static ResponseDefinitionBuilder problem(int status, String code, boolean retryable) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/problem+json").withBody("""
                {"status": %d, "detail": "Reason of the service", "code": "%s", "retryable": %s}"""
                .formatted(status, code, retryable));
    }

    private AiServiceException generateFails() {
        AiServiceException failure = catchThrowableOfType(AiServiceException.class,
                () -> client.generate("Haus", GERMAN));
        assertThat(failure).isNotNull();
        return failure;
    }

    private void waitForTheEndOfThePause() {
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(10))
                .until(() -> circuits.aiTextState() == CircuitState.TESTING);
    }

    private static int calls(String path) {
        return AI.findAll(postRequestedFor(urlEqualTo(path))).size();
    }
}
