-- The name of the deck in Anki that receives the approved cards. Empty until the user chooses one.
ALTER TABLE decks ADD COLUMN anki_deck varchar(500);

-- The number of the note in Anki, for cards that were sent there or imported from there.
ALTER TABLE cards ADD COLUMN anki_note_id bigint;

-- The last safety net: one note in Anki belongs to at most one card of a user.
CREATE UNIQUE INDEX uq_cards_user_anki_note ON cards (user_id, anki_note_id) WHERE anki_note_id IS NOT NULL;
