package com.ankivocab.client;

import java.util.List;

/** One note in Anki. The fields are HTML, in the order of the note type. */
public record AnkiNote(long id, String noteType, List<String> fields, List<Long> cardIds) {

    public String front() {
        return fields.isEmpty() ? "" : fields.getFirst();
    }
}
