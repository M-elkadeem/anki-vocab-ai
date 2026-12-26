package com.ankivocab.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ankivocab.entity.CardText;
import org.junit.jupiter.api.Test;

class AnkiFormatTest {

    @Test
    void readsACardOfTheOriginalScript() {
        assertThat(AnkiFormat.plain("der Hafen [sound:google-e7d5.mp3]")).isEqualTo("der Hafen");
        assertThat(AnkiFormat.readBack("harbor, port<br><br><i>Das Schiff ist im Hafen.</i> [sound:google-f2.mp3]"))
                .isEqualTo(new CardText("harbor, port", "Das Schiff ist im Hafen.", null, null));
    }

    @Test
    void readsOtherFormatsAsMeaning() {
        assertThat(AnkiFormat.readBack("<div>to&nbsp;eat</div><div>a &lt; b</div>"))
                .isEqualTo(new CardText("to eat a < b", null, null, null));
        assertThat(AnkiFormat.readBack("<br>")).isEqualTo(new CardText(null, null, null, null));
    }

    @Test
    void textCannotBecomeHtmlAndIsReadBackUnchanged() {
        CardText text = new CardText("a <b> & \"c\"", "Größer als <i>?", "noun", "die Größe");
        String back = AnkiFormat.back(text, "x.mp3");

        assertThat(back).isEqualTo("a &lt;b&gt; &amp; &quot;c&quot;<br><br><i>Größer als &lt;i&gt;?</i> [sound:x.mp3]"
                + "<br><br><small>die Größe</small>");
        assertThat(AnkiFormat.readBack(back).meaning()).isEqualTo(text.meaning());
        assertThat(AnkiFormat.readBack(back).exampleSentence()).isEqualTo(text.exampleSentence());
    }
}
