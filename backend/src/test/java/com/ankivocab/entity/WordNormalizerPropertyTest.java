package com.ankivocab.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Rules that must hold for every text, checked with 1000 random ones each. */
class WordNormalizerPropertyTest {

    @Property
    void normalizingTwiceChangesNothing(@ForAll String word) {
        String once = WordNormalizer.normalize(word);
        assertThat(WordNormalizer.normalize(once)).isEqualTo(once);
    }

    @Property
    void spacesAroundTheWordDoNotMatter(@ForAll String word) {
        assertThat(WordNormalizer.normalize(" \t" + word + "\n")).isEqualTo(WordNormalizer.normalize(word));
    }

    @Property
    void bothUnicodeFormsAreTheSameWord(@ForAll String word) {
        assertThat(WordNormalizer.normalize(Normalizer.normalize(word, Normalizer.Form.NFD)))
                .isEqualTo(WordNormalizer.normalize(word));
    }
}
