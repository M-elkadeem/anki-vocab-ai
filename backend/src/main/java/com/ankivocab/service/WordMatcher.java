package com.ankivocab.service;

import com.ankivocab.entity.WordNormalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Finds the same word in different spellings, because people write the front of a card in many ways:
 * "Zug", "der Zug", "der Zug (Pl. die Züge)" or "der Zugführer / die Zugführerin".
 *
 * @param <T> what is found, for example a note in Anki
 */
class WordMatcher<T> {

    private static final Map<String, Set<String>> ARTICLES = Map.of("de", Set.of("der", "die", "das"));

    /** The article is null if there is none. */
    private record Name(String article, String word) {

        /** "der See" (lake) and "die See" (sea) are different words. */
        boolean canBe(Name other) {
            return article == null || other.article == null || article.equals(other.article);
        }
    }

    private record Entry<T>(Name name, T value) {
    }

    private final Set<String> articles;
    private final Map<String, List<Entry<T>>> entries = new HashMap<>();

    WordMatcher(String language) {
        this.articles = ARTICLES.getOrDefault(language.split("-")[0], Set.of());
    }

    void add(String text, T value) {
        for (Name name : names(text)) {
            entries.computeIfAbsent(name.word(), word -> new ArrayList<>()).add(new Entry<>(name, value));
        }
    }

    Optional<T> find(String text) {
        return names(text).stream()
                .flatMap(name -> entries.getOrDefault(name.word(), List.of()).stream()
                        .filter(entry -> name.canBe(entry.name())))
                .map(Entry::value)
                .findFirst();
    }

    private List<Name> names(String text) {
        // Remarks in brackets and plural forms are not part of the word.
        String main = text.replaceAll("\\([^)]*(\\)|$)", " ").replaceAll("\\bPl\\..*", "");
        List<Name> names = new ArrayList<>();
        for (String part : main.split("/")) {
            String word = WordNormalizer.normalize(part);
            if (!word.isEmpty()) {
                names.add(name(word));
            }
        }
        return names.isEmpty() ? List.of(new Name(null, WordNormalizer.normalize(text))) : names;
    }

    private Name name(String word) {
        int space = word.indexOf(' ');
        if (space > 0) {
            String first = word.substring(0, space).toLowerCase(Locale.ROOT);
            if (articles.contains(first)) {
                // With an article it is a noun, so "die mutter" means "die Mutter".
                String noun = word.substring(space + 1);
                return new Name(first, noun.substring(0, 1).toUpperCase(Locale.ROOT) + noun.substring(1));
            }
        }
        return new Name(null, word);
    }
}
