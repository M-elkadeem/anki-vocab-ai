package com.ankivocab.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ankivocab.entity.WordNormalizer;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class WordMatcherPropertyTest {

    @Provide
    Arbitrary<String> front() {
        return Arbitraries.of("der", "die", "das", "See", "see", "Koch", "Köchin", "gehen", " ", "  ", "/", "(", ")",
                        "Pl.", "ß", "😀", "\u0301", "\u00a0")
                .list().ofMinSize(1).ofMaxSize(7).map(parts -> String.join("", parts));
    }

    @Provide
    Arbitrary<String> noun() {
        return Arbitraries.strings().withChars("abcxyzäöüß").ofMinLength(1).ofMaxLength(12);
    }

    @Property
    void everyFrontFindsItself(@ForAll("front") String front) {
        assertThat(matches(front, front)).isTrue();
    }

    @Property
    void anyTextIsAccepted(@ForAll String front, @ForAll String word) {
        matches(front, word);
    }

    @Property
    void theOrderDoesNotMatter(@ForAll("front") String one, @ForAll("front") String other) {
        assertThat(matches(one, other)).isEqualTo(matches(other, one));
    }

    @Property
    void aNounIsFoundWithAndWithoutItsArticle(@ForAll("noun") String letters) {
        String noun = "H" + letters;
        for (String article : List.of("der ", "die ", "das ")) {
            assertThat(matches(article + noun, noun)).isTrue();
            assertThat(matches(noun, article + noun + " (Pl. die " + noun + "en)")).isTrue();
        }
        assertThat(matches("der " + noun, "die " + noun)).isFalse();
    }

    @Property
    void plainWordsMatchOnlyIfTheyAreEqual(@ForAll("noun") String one, @ForAll("noun") String other) {
        assertThat(matches(one, other)).isEqualTo(WordNormalizer.normalize(one).equals(WordNormalizer.normalize(other)));
    }

    private static boolean matches(String front, String word) {
        WordMatcher<Integer> matcher = new WordMatcher<>("de");
        matcher.add(front, 1);
        return matcher.find(word).isPresent();
    }
}
