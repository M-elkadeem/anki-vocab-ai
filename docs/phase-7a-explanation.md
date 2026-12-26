# Phase 7, Part A: Connecting the app to Anki

## What exists now

The backend talks to the Anki program on your computer. It sends approved cards there, checks which words you already have, and can copy your existing cards into PostgreSQL.

| Method and path | What it does |
|---|---|
| `GET /api/anki/decks` | the names of your decks in Anki |
| `PUT /api/decks/{deckId}/anki-deck` | chooses the Anki deck for a deck in the app, or creates a new one |
| `POST /api/decks/{deckId}/send-to-anki` | sends all approved cards of a deck |
| `POST /api/cards/{id}/send-to-anki` | sends one approved card |
| `POST /api/anki/import` | copies cards from Anki into the app |
| `POST /api/batches` | now also skips words that Anki already has, and shows them |

**What the app never does:** change or delete something that is already in Anki. The class `AnkiClient` has no method for that, and every Anki test checks it.

## Which number goes where

The app has three kinds of numbers, and it is easy to mix them up.

| Number | Where you find it | Where you use it |
|---|---|---|
| **deck** number | `id` in `GET /api/decks` | everything under `/api/decks/{deckId}/...` |
| **card** number | `id` in `GET /api/cards` | everything under `/api/cards/{id}/...` |
| **batch** number | `id` in the answer of `POST /api/batches` | everything under `/api/batches/{id}/...` |

Names such as "Lektion 7" also exist twice: as a deck in the app and as a deck in Anki. `PUT /api/decks/{deckId}/anki-deck` connects the two.

## Try it on Windows with IntelliJ

You need the database, the backend and Anki. The AI service is not needed, and this test uses no AI credit.

**Start**

1. Open Docker Desktop and Anki. In the IntelliJ terminal (**Alt+F12**):

   ```powershell
   docker compose up -d
   ```

2. Stop `BackendApplication` if it still runs, then start it again.
3. Open <http://localhost:8081/swagger-ui.html>, log in, and paste the token into **Authorize**.

**Send your first cards into a deck called "Test"**

4. `GET /api/decks`. Write down the `id` of "Lektion 7". This is your **deck number**.
5. `PUT /api/decks/{deckId}/anki-deck`. Put the **deck number** into `deckId`, and this into the body:

   ```json
   {"ankiDeck": "Test", "createNew": true}
   ```

   You see `"ankiDeck": "Test"`, and a deck "Test" appears in Anki.
6. `POST /api/decks/{deckId}/send-to-anki` with the same **deck number**. You see `"sent": 2`.
7. Look at the deck "Test" in Anki. It has Fahrrad and Tisch, with sound.
8. Execute step 6 again. You see `"sent": 0`, and Anki still has two cards.

**See how words are skipped**

9. `POST /api/batches` with your **deck number** as `deckId`:

   ```json
   {"deckId": 2, "words": ["Hafen", "Köchin"]}
   ```

   You see `"createdCards": 0`, and `alreadyInAnki` shows "der Hafen" and "der Koch / die Köchin" with their decks.

**Import your cards**

10. Connect the app's deck to the real "Lektion 7". Repeat step 5 with this body. It only sets the connection:

    ```json
    {"ankiDeck": "Lektion 7"}
    ```

11. `POST /api/anki/import` with this body. No number is needed:

    ```json
    {"learningLanguage": "de", "meaningLanguage": "en", "level": "A1"}
    ```

    After a few seconds you see `"imported": 520` and one entry per Anki deck.
12. `GET /api/cards` with `status` = `PUSHED`. You see `"totalItems": 522`: your 520 cards and the two from step 6.

From now on, approved cards of this deck go into your real "Lektion 7". To test more, connect it to "Test" again.

## New words

- **Integration**: a connection to another program.
- **AnkiConnect**: the add-on that lets other programs talk to Anki over HTTP on port 8765.
- **Note and card**: in Anki, a note is the content, and a card is one question made from it. With the type "Basic", each note has one card.
- **Idempotent**: doing it twice has the same effect as doing it once.
- **Hash**: a short fingerprint of a file. The same content always gives the same fingerprint.
- **Base64**: a way to write a file, such as an MP3, as text inside JSON.
- **Import**: copying data from another program into this one.

## The journey of an approved card

1. `AnkiPushService` reads all fronts from Anki (0.2 seconds for 520 cards).
2. If the word is already there, the card stays `APPROVED` and you see the reason.
3. The two MP3 files are saved in Anki.
4. The note is added to the chosen deck. The front is the word with its sound. The back has the meaning, the sentence with its sound, and the notes.
5. The card becomes `PUSHED` and remembers the number of the note.

## The files

| File | Job |
|---|---|
| `AnkiClient` | the calls to AnkiConnect: reading and adding only |
| `AnkiFormat` | turns a card into the HTML for Anki, and back |
| `WordMatcher` | finds the same word in different spellings |
| `AnkiPushService` | sends cards |
| `AnkiImportService` | copies cards into the database |
| `V4__connect_anki.sql` | the new columns |

## Design decisions

### A card gets into Anki only once

A double click, or a crash at the wrong moment, must not add a card twice. Two systems are involved, Anki and PostgreSQL, and there is no common transaction for both. The dangerous moment is after Anki has saved the note and before the database knows it.

The solution is that sending twice is harmless. The front is the same each time, also the name of the sound file, because the name is a hash of the sound. So Anki itself refuses the second note. The app then finds the existing note, sees that its content is the same, and connects the card to it.

The other order, first `PUSHED` and then sending, would be worse. After a crash, the card would look finished but would be missing in Anki.

### What counts as the same word

Your cards have fronts such as "der Zug (Pl. die Züge)" or "der Koch / die Köchin". A simple comparison with "Zug" or "Köchin" would find nothing, and you would pay for a word that you already have. So `WordMatcher` ignores articles, brackets and plural remarks, and splits at "/".

It is careful where the meaning changes: "der See" (lake) and "die See" (sea) are different, and so are "Essen" and "essen".

It looks at all decks in Anki, not only the connected one.

### If Anki is closed

- **Submitting words** still works. The answer says `"ankiChecked": false`, so you know that nobody looked. When you send the cards later, they are checked again.
- **Sending** answers `503` with the hint to open Anki. The cards stay `APPROVED`, so nothing is lost.

### A new Anki deck needs `createNew`

Without it, a typing mistake such as "Lektoin 7" would silently create a wrong deck.

### Imported cards are `PUSHED`

They are already in Anki, so there is nothing to review or send. The import can be repeated: the number of the note shows which cards are already here.

If the app has no deck for an Anki deck, the import creates one with the same name.

The sounds are not imported. They would be about 1,000 files that you already have in Anki.

### Text is escaped

Anki shows HTML. If a meaning contains `<`, it is written as `&lt;`. Otherwise the text could break the card, or bring foreign HTML into Anki.

## The tests

There are 171 backend tests. A stand-in for Anki answers over real HTTP and refuses duplicates like the real one. The tests cover, among others:

- eight clicks at the same time: one card in Anki
- a second click exactly while the first one is being saved
- a crash between Anki and the database
- Anki closing in the middle of the work
- two imports at the same time
- after every Anki test: only reading and adding actions were used

I also ran the import against your real Anki, into a temporary database. All 520 cards arrived, and a comparison before and after showed that nothing in Anki had changed. For sending, I used a stand-in, so your step 6 is the first time that this app really writes into Anki.

## Left for later

- Part B: automatic retries, the circuit breaker, request keys against doubles, and the sync script for the time when the app is online.
- Everyone with an account on this backend sees the same Anki. On your own computer that is fine. Online, the backend cannot reach your Anki, and the sync script takes over.
- A changed card is not updated in Anki. That would break the promise above.
- Imported sounds, if you want to listen inside the app.

## Interview questions

**How do you keep two systems consistent without a common transaction?**
Do the outside step first, make it safe to repeat, and save the result afterwards. After a crash, repeating leads to the correct state.

**What does idempotent mean here?**
Sending a card twice gives the same result as sending it once: one note in Anki, and the status `PUSHED`.

**Why do you check for duplicates in the app if Anki does it too?**
Anki only compares the exact front. The app also understands articles and plural remarks, and it checks before the AI is paid.

**What happens if the other system is down?**
The user gets a clear message, the status does not change, and nothing is lost. For new words the check is optional, so work can continue.

**Why is there no transaction around the calls to Anki?**
A transaction cannot undo something in Anki. It would only block a database connection while waiting.

**How do you protect the user's existing data?**
The client class can only read and add. What does not exist in the code cannot be called by mistake.

**How did you test without the real Anki?**
With a small HTTP server that behaves like it. It can also close in the middle of the work, which is hard to do with the real program.

## Explain it back

1. What happens if you click "send" twice?
2. The backend crashes right after Anki has saved the card. What happens next time?
3. Why is "Köchin" found, but "Essen" not found when Anki has "essen"?
4. Why do imported cards have the status `PUSHED`?
5. Why does the app not create a missing Anki deck by itself?
