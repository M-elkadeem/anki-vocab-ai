package com.ankivocab.client;

import com.ankivocab.entity.CardText;
import com.ankivocab.entity.LanguageLevel;
import java.net.http.HttpClient;
import java.util.function.Supplier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Calls the Python service. Every problem becomes an AiServiceException. */
@Component
@EnableConfigurationProperties(AiProperties.class)
public class AiServiceClient {

    /** The languages and the level come from the deck. */
    public record Languages(String learning, String meaning, LanguageLevel level) {
    }

    /** If knownWord is false, only the suggestion can have a value. */
    public record GeneratedCard(boolean knownWord, String suggestion, String meaning, String exampleSentence,
                                String wordType, String notes, String spokenWord) {

        public CardText text() {
            return new CardText(meaning, exampleSentence, wordType, notes);
        }
    }

    /** If fitsCard is false, the user asked for something that is not a change of the card. */
    public record RevisedCard(boolean fitsCard, String meaning, String exampleSentence, String wordType,
                              String notes) {

        public CardText text() {
            return new CardText(meaning, exampleSentence, wordType, notes);
        }
    }

    private record GenerateBody(String word, String learningLanguage, String meaningLanguage, LanguageLevel level) {
    }

    private record ReviseBody(String word, String learningLanguage, String meaningLanguage, LanguageLevel level,
                              String meaning, String exampleSentence, String wordType, String notes,
                              String request) {
    }

    private record AudioBody(String text, String language) {
    }

    private record Problem(String code, String detail) {
    }

    private final RestClient http;

    public AiServiceClient(AiProperties properties) {
        // Java would first offer HTTP/2, which the Python server does not support.
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(properties.readTimeout());
        this.http = RestClient.builder().baseUrl(properties.url()).requestFactory(factory).build();
    }

    public GeneratedCard generate(String word, Languages languages) {
        return post("/generate",
                new GenerateBody(word, languages.learning(), languages.meaning(), languages.level()),
                GeneratedCard.class);
    }

    /** Without a request, the AI writes a new version by itself. */
    public RevisedCard revise(String word, CardText current, Languages languages, String request) {
        return post("/revise",
                new ReviseBody(word, languages.learning(), languages.meaning(), languages.level(),
                        current.meaning(), current.exampleSentence(), current.wordType(), current.notes(), request),
                RevisedCard.class);
    }

    /** Returns an MP3. */
    public byte[] speak(String text, String language) {
        return post("/audio", new AudioBody(text, language), byte[].class);
    }

    private <T> T post(String path, Object body, Class<T> answerType) {
        T answer = translateErrors(() -> http.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(answerType));
        if (answer == null) {
            throw new AiServiceException("bad_answer", "The AI service gave an empty answer", null);
        }
        return answer;
    }

    private static <T> T translateErrors(Supplier<T> call) {
        try {
            return call.get();
        } catch (RestClientResponseException e) {
            Problem problem = readProblem(e);
            throw new AiServiceException(problem.code(), problem.detail(), e);
        } catch (ResourceAccessException e) {
            throw new AiServiceException("unreachable",
                    "The AI service does not answer. Is it running?", e);
        } catch (RestClientException e) {
            throw new AiServiceException("bad_answer", "The AI service gave an answer that cannot be used", e);
        }
    }

    private static Problem readProblem(RestClientResponseException e) {
        try {
            Problem problem = e.getResponseBodyAs(Problem.class);
            if (problem != null && problem.detail() != null) {
                return problem;
            }
        } catch (RuntimeException unreadable) {
            // Not our JSON format, so use the general message below.
        }
        return new Problem("unknown", "The AI service answered with the error " + e.getStatusCode().value());
    }
}
