package com.ankivocab.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WordNormalizerTest {

    @Test
    void removesExtraWhitespace() {
        assertThat(WordNormalizer.normalize("  guten \t  Tag\u00A0")).isEqualTo("guten Tag");
    }

    @Test
    void treatsBothUnicodeFormsOfAnUmlautAsTheSameWord() {
        assertThat(WordNormalizer.normalize("Tu\u0308r")).isEqualTo("T\u00FCr");
    }

    @Test
    void keepsCaseBecauseItChangesTheMeaningInGerman() {
        assertThat(WordNormalizer.normalize("Essen")).isNotEqualTo(WordNormalizer.normalize("essen"));
    }
}
