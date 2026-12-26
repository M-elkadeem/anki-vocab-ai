package com.ankivocab.entity;

import java.text.Normalizer;

/** Builds the form of a word that is compared when looking for duplicates. */
public final class WordNormalizer {

    private WordNormalizer() {
    }

    /**
     * Trims the word, collapses inner whitespace and uses one Unicode form for characters such as
     * "ü", which can be stored in two ways. Case is kept on purpose: in German, "Essen" (food) and
     * "essen" (to eat) are different words.
     */
    public static String normalize(String word) {
        String composed = Normalizer.normalize(word, Normalizer.Form.NFC);
        return composed.replaceAll("(?U)\\s+", " ").strip();
    }
}
