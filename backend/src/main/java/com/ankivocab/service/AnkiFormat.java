package com.ankivocab.service;

import com.ankivocab.entity.CardText;
import com.ankivocab.entity.WordNormalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

/** The HTML of the cards in Anki. It looks like the cards of the original script, plus the notes. */
final class AnkiFormat {

    private static final Pattern SOUND = Pattern.compile("\\[sound:[^\\]]*\\]");
    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    /** Meaning, empty line, sentence in italics. */
    private static final Pattern BACK = Pattern.compile("(?is)(.*?)(?:<br\\s*/?>\\s*){2}<i>(.*?)</i>.*");

    private AnkiFormat() {
    }

    static String front(String word, String soundFile) {
        return escape(word) + sound(soundFile);
    }

    static String back(CardText text, String soundFile) {
        String back = escape(text.meaning()) + "<br><br><i>" + escape(text.exampleSentence()) + "</i>"
                + sound(soundFile);
        return text.notes() == null ? back : back + "<br><br><small>" + escape(text.notes()) + "</small>";
    }

    /** The text of a field, without sounds and HTML. */
    static String plain(String html) {
        String withoutSound = SOUND.matcher(html).replaceAll(" ");
        String text = HtmlUtils.htmlUnescape(TAG.matcher(withoutSound).replaceAll(" "));
        return WordNormalizer.normalize(text.replace("\u0000", ""));
    }

    /** Reads the back of a card. If it has another format, everything is the meaning. */
    static CardText readBack(String html) {
        Matcher matcher = BACK.matcher(html);
        if (matcher.matches()) {
            return new CardText(emptyToNull(plain(matcher.group(1))), emptyToNull(plain(matcher.group(2))), null, null);
        }
        return new CardText(emptyToNull(plain(html)), null, null, null);
    }

    private static String sound(String file) {
        return file == null ? "" : " [sound:" + file + "]";
    }

    /**
     * The AI and the user write plain text, so "<" must not become HTML in Anki. A "[" would start a command
     * such as "[sound:...]" or "[latex]".
     */
    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8").replace("[", "&#91;");
    }

    private static String emptyToNull(String text) {
        return text.isEmpty() ? null : text;
    }
}
