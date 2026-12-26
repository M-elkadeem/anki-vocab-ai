package com.ankivocab.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WordMatcherTest {

    /** The fronts are written like the ones in a real collection. */
    @ParameterizedTest
    @CsvSource({
            "Zug, Zug, true",
            "Zug, der Zug, true",
            "der Zug, Zug, true",
            "Zug, der Zug (Pl. die Züge), true",
            "Mutter, die mutter, true",
            "Köchin, der Koch / die Köchin, true",
            "der Koch, der Koch / die Köchin, true",
            "Studentin, der Student / die Studentin Pl.: die Studenten / die Studentinnen, true",
            "helfen, helfen (du hilfst er hilft), true",
            "Adresse, die Adresse (z. B. Goethestr. 7, true",
            "der See, die See, false",
            "Essen, essen, false",
            "essen, das Essen, false",
            "Fahrrad, Fahrrad fahren, false",
            "Haus, das Rathaus, false",
            "die, die Note, false"})
    void findsTheSameGermanWord(String word, String front, boolean same) {
        assertThat(matcher("de", front).find(word).isPresent()).isEqualTo(same);
    }

    @ParameterizedTest
    @CsvSource({"en, die hard, Hard, false", "fr, maison, maison, true", "de-AT, das Haus, Haus, true"})
    void articlesDependOnTheLanguage(String language, String front, String word, boolean same) {
        assertThat(matcher(language, front).find(word).isPresent()).isEqualTo(same);
    }

    private static WordMatcher<String> matcher(String language, String front) {
        WordMatcher<String> matcher = new WordMatcher<>(language);
        matcher.add(front, front);
        return matcher;
    }
}
