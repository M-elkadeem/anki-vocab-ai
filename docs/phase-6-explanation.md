# Phase 6: Cards made in the background, and your review

## What exists now

You send a list of words and get an answer at once. The backend then makes the cards in the background: it asks the AI service for the text and the audio and saves both in PostgreSQL. After that you decide about each card.

| Method and path | What it does |
|---|---|
| `POST /api/batches` | starts the work and answers at once |
| `GET /api/batches/{id}` | progress: cards per status, and `finished` |
| `POST /api/batches/{id}/approve-all` | approves all good cards, and lists the ones it left out with the reason |
| `POST /api/batches/{id}/retry-all` | tries failed cards and missing audio again |
| `GET /api/cards?batchId=` | the cards of one batch (new filter) |
| `PATCH /api/cards/{id}` | edit by hand; a new sentence also gets new audio |
| `POST /api/cards/{id}/approve`, `/reject`, `/reopen` | your decision, and taking it back |
| `POST /api/cards/{id}/ask-ai` | tell the AI what to change, for example "use a sentence about work" |
| `POST /api/cards/{id}/new-version` | the AI writes another version by itself |
| `POST /api/cards/{id}/undo` | back to the text before the last change |
| `POST /api/cards/{id}/accept-suggestion` | use the suggested word instead of the misspelled one |
| `POST /api/cards/{id}/retry` | try one failed card again |
| `GET /api/cards/{id}/history` | every status the card had |
| `GET /api/audio/{token}` | plays a sound; the links are inside each card |

The AI service got one new endpoint, `POST /revise`, which changes one card.

The original script `anki_vocab_adder.py` now checks Anki for duplicates **before** it asks the AI, so words you already have cost nothing.

## Try it on Windows with IntelliJ

Three things have to run: the database, the AI service and the backend.

1. Open Docker Desktop. In the IntelliJ terminal (**Alt+F12**), start the database:

   ```powershell
   docker compose up -d
   ```

2. In the same terminal, start the AI service and leave it open:

   ```powershell
   .\.venv\Scripts\python.exe ai-service\run.py
   ```

3. Start `BackendApplication` in IntelliJ with the green arrow.
4. Open <http://localhost:8081/swagger-ui.html>. Log in with `POST /api/auth/login`, copy the `accessToken`, click **Authorize** and paste it.
5. `POST /api/batches` with your `deckId` and `"words": ["Fahrrad", "Tihsc"]`. You get `202` and an `id`.
6. `GET /api/batches/{id}` with that id. After a few seconds you see `"finished": true` and `"PENDING_REVIEW": 2`.
7. `GET /api/cards` with `batchId`. `Fahrrad` is complete. `Tihsc` has `"problem": "UNKNOWN_WORD"` and `"suggestion": "Tisch"`.
8. **Listen:** copy the `sentenceAudioUrl` of `Fahrrad` without the quotes into a new browser tab. A player opens. Do not use the small player inside Swagger. In Phase 5 it stayed at 0:00.
9. `POST /api/cards/{id}/ask-ai` for `Fahrrad` with `"request": "use a sentence about work"`. The sentence changes. `undo` brings the old one back.
10. `accept-suggestion` for `Tihsc`. The word becomes `Tisch` and the card is made.
11. `POST /api/batches/{id}/approve-all`. You see `"approved": 2`.

The cards you created in earlier phases are still `NEW`. The backend finds them at its first start and makes them, which is a small number of AI calls.

`/generate`, `ask-ai` and `new-version` use a little AI credit. Audio and the tests cost nothing.

## New words

- **Asynchronous**: the caller does not wait for the work to finish.
- **Thread**: one line of work inside a program. Several threads work at the same time.
- **Thread pool**: a fixed group of threads that take one task after another.
- **Queue**: the list of work that waits.
- **State machine**: a fixed list of statuses, and rules for which one can follow which.
- **Transaction**: a group of database changes that are saved completely or not at all.
- **Race condition**: a bug that only appears when two things happen at almost the same time.
- **Optimistic locking**: nobody is blocked. When saving, the version number shows whether someone else was faster.
- **Event**: a message inside the program, here "there are new cards".

## The journey of a word

1. `BatchService` saves the cards as `NEW` and publishes the event `CardsWaiting`.
2. After the commit, `GenerationWorkers` wakes up its four threads.
3. A thread takes the oldest `NEW` card and sets it to `GENERATING`. This is one short transaction.
4. It calls the AI service. No transaction is open during this time.
5. It saves the text (`GENERATED`), makes two sounds, saves them and sets the card to `PENDING_REVIEW`.
6. The thread takes the next card, until none is left.

If something goes wrong, the card becomes `FAILED` with a reason that you can read.

## The files

| File | Job |
|---|---|
| `CardStatus` | which status can follow which |
| `CardWorkflow` | the only place that changes a status; it also writes the history |
| `GenerationWorkers` | the threads: start, wake up, stop |
| `GenerationService` | the steps for one card |
| `AiServiceClient` | HTTP calls to the Python service |
| `CardEditService` | changes to the text: by hand, by the AI, undo |
| `CardReviewService` | your decisions, for one card or a batch |
| `AudioLinks` | makes and checks the links to the sounds |
| `V3__add_card_workflow.sql` | the new tables and columns |

## Design decisions

### The database is the queue

The waiting cards are simply the rows with status `NEW`. A queue in memory would be empty after a restart. Here nothing is lost: at the start, cards in `GENERATING` or `GENERATED` go back to `NEW` and the workers continue. A card that already has its text only gets the missing audio, so the AI is not paid twice.

Larger systems often use a separate message queue such as RabbitMQ or Kafka. For four workers, that would be one more program to run without a benefit.

### Two workers never take the same card

```sql
select id from cards where status = 'NEW' order by id limit 1 for update skip locked
```

`FOR UPDATE` locks the row. `SKIP LOCKED` makes the next worker pass over a locked row instead of waiting for it.

This works for one running backend. With several copies, the recovery at the start would also reset cards that another copy is working on. That would need a time stamp per card.

### No transaction during AI calls

An AI call takes seconds. An open transaction would block a database connection for that time, and a few slow calls could stop the whole backend. So each step is: read, close, call, open, save.

The price: the card can change during the call. For example, you approve it while the AI is still writing. The version number shows this, and the AI's text is thrown away with `409 Conflict` instead of overwriting an approved card.

### Wake up after the commit

`@TransactionalEventListener` waits until the new cards are really saved. If the workers started earlier, they would look into the table and find nothing.

### Four workers

This is also the limit for background AI calls at the same time. More would be faster, but the AI provider answers "too many requests" at some point. The number is `app.generation.workers` in `application.yml`.

### Audio links work without a login

A browser tab cannot send your login token. So each link contains its own small signed token. It opens this one sound for one hour, and it cannot be used as a login. The price: whoever gets the link can also listen for one hour. For a spoken example sentence this is acceptable.

### Audio is stored in PostgreSQL

One place for everything, and one backup. Files of about 10 to 30 KB are no problem for a database. With many users, file storage such as S3 would be better.

The sounds have their own table, so a list of cards does not load them.

### The AI help has limits

- 10 AI changes per card and 300 characters per request, because each call costs money.
- The counter goes up **before** the call, in one database statement. Otherwise ten quick clicks could all pass the check at the same time.
- If the AI service fails, the change is given back.
- Questions that are not about the card get `422`. They still count, because the AI was asked.
- Sometimes the AI has nothing to improve and returns the same text. That also counts.

### Undo keeps snapshots

Before each change, the old text is copied to `card_snapshots`. Undo takes the newest copy and deletes it. There is no redo.

### Problems are not a status

A card without audio is still a normal card in review. So `problem` is its own field next to the status. "Approve all" leaves these cards out.

## The tests

There are 128 backend tests and 66 tests for the AI service. A fake AI service answers over real HTTP, so they cost nothing. The tests cover, among others:

- 40 words with four workers: each word is made exactly once
- 16 AI requests at the same time: exactly 10 get through
- approving a card while the AI is changing it
- stopping and starting with unfinished cards
- another user, who gets `404` everywhere
- the complete table of allowed status changes

I also ran everything together once with the real AI (seven calls), and played a sound through its link in a browser.

## Left for later

- Phase 7: sending approved cards to Anki, and automatic retries.
- Sounds that no card uses any more stay in the database. A small cleanup job can remove them.
- The AI service has no login. It must not be reachable from outside in Phase 9.

## Interview questions

**Why does `POST /api/batches` return 202 and not 201?**
The work is accepted but not finished. The client can follow it at the URL in `Location`.

**What happens if the server crashes in the middle of a batch?**
The status of each card is in the database. At the next start, unfinished cards go back to the queue. At worst, one AI call per worker is repeated.

**How do you stop two threads from taking the same card?**
With a row lock: `SELECT ... FOR UPDATE SKIP LOCKED` and the change to `GENERATING` in the same transaction.

**Why not simply use `@Async`?**
It starts work in another thread, but the waiting work is only in memory. After a restart it would be gone.

**Why is there no transaction around the AI call?**
It would hold a database connection for seconds. The connection pool is small, so slow AI answers would block normal requests.

**Optimistic or pessimistic locking?**
Both, for different cases. Workers fight for the same cards all the time, so they use a row lock. Two edits of the same card are rare, so a version number is enough.

**Why check the limit in the `UPDATE` and not in Java?**
Between reading and writing, another request can do the same. `update ... where ai_changes < 10` checks and counts in one step.

**Why a state machine?**
The rules are in one place. No endpoint can, for example, approve a failed card by accident, and every change is in the history.

**How would you scale this?**
Several backends with a time stamp per claimed card, then a message queue if the database becomes the limit, and file storage for the audio.

## Explain it back

1. What happens between `202` and `PENDING_REVIEW`?
2. Why must the workers wake up only after the commit?
3. You approve a card while the AI is changing it. Who wins, and why?
4. Why can the audio link be opened without a login, and what can it not do?
5. What would go wrong with a queue in memory?
