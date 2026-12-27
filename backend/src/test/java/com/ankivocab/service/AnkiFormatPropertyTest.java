package com.ankivocab.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ankivocab.entity.CardText;
import com.ankivocab.entity.WordNormalizer;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What goes into Anki must come back as the same text, however strange it is. */
class AnkiFormatPropertyTest {

    /** Ordinary letters, mixed with everything that has a special meaning in Anki or HTML. */
    @Provide
    Arbitrary<String> trickyText() {
        return Arbitraries.of("Haus", "ü", "ß", " ", "(", ")", "/", "<", ">", "&", "&lt;", "&amp;", "\"", "'",
                        "<br>", "<br><br>", "<i>", "</i>", "[sound:", "[sound:x.mp3]", "]", "\\", "$1", "\n", "😀")
                .list().ofMinSize(1).ofMaxSize(8).map(parts -> String.join("", parts))
                .filter(text -> !text.isBlank());
    }

    @Property
    void theFrontIsReadBackUnchanged(@ForAll("trickyText") String word) {
        assertThat(AnkiFormat.plain(AnkiFormat.front(word, "x.mp3"))).isEqualTo(WordNormalizer.normalize(word));
    }

    @Property
    void theBackIsReadBackUnchanged(@ForAll("trickyText") String meaning, @ForAll("trickyText") String sentence) {
        CardText text = new CardText(meaning, sentence, null, meaning);
        CardText read = AnkiFormat.readBack(AnkiFormat.back(text, "x.mp3"));

        assertThat(read.meaning()).isEqualTo(WordNormalizer.normalize(meaning));
        assertThat(read.exampleSentence()).isEqualTo(WordNormalizer.normalize(sentence));
    }

    /** Otherwise Anki would try to play a file that a text names. */
    @Property
    void onlyTheAppCanAddASound(@ForAll("trickyText") String text) {
        assertThat(AnkiFormat.front(text, null)).doesNotContain("[sound:");
        assertThat(AnkiFormat.front(text, "x.mp3")).containsOnlyOnce("[sound:").endsWith("[sound:x.mp3]");
    }

    @Property
    void anyHtmlCanBeRead(@ForAll String html) {
        assertThat(AnkiFormat.plain(html)).doesNotContain("\u0000");
        AnkiFormat.readBack(html);
    }

    @Example
    void cardsThatWereSentBeforeAreStillRecognised() {
        assertThat(AnkiFormat.plain("a [b]")).isEqualTo(AnkiFormat.plain(AnkiFormat.front("a [b]", null)));
    }
}
