# Phase 7, Part B: Making the app reliable

## What exists now

The app can handle it when another program is down, slow, or asked twice.

| Situation | What happens now |
|---|---|
| A card fails because the AI service is down | It is tried again by itself, with longer and longer pauses |
| Many calls fail in a row | The app stops calling that service for a while (circuit breaker) |
| The same request arrives twice | With an `Idempotency-Key`, the work is done once |
| The app is online and cannot reach your Anki | The script `anki-sync` on your computer does the last step |

New in the API:

| Method and path | What it does |
|---|---|
| `GET /api/status` | shows whether the AI service and Anki are `OK`, `PAUSED` or `TESTING` |
| `POST /api/batches` and `POST /api/decks/{deckId}/send-to-anki` | accept the optional header `Idempotency-Key` |
| `GET /api/cards` | also shows `failedAttempts` and `nextRetryAt` |
| `GET /api/batches/{id}` | also shows `waitingForRetry` |
| `POST /api/sync/plan` and `POST /api/sync/result` | used by the script, not by you |

The promise still holds: the app and the script never change or delete anything in Anki.

## Try it on Windows with IntelliJ

This test uses the AI for five words. Do parts 1 and 2 without a long break: the longer the AI service stays off, the longer the pauses get.

**Start, but leave the AI service off**

1. Open Docker Desktop and Anki. If the AI service is running, stop it. In the IntelliJ terminal (**Alt+F12**):

   ```powershell
   docker compose up -d
   ```

2. This phase has two new libraries. Right-click `backend/pom.xml`, then **Maven** and **Sync Project** (or **Reload project**).
3. Stop `BackendApplication` if it runs, then start it again.
4. Open <http://localhost:8081/swagger-ui.html>, log in, and paste the token into **Authorize**.

**Part 1: No doubles, and a failure**

5. `POST /api/batches`. Write `test-1` into the field `Idempotency-Key`, and this into the body (2 is your **deck number** of "Lektion 7"):

   ```json
   {"deckId": 2, "words": ["Teller", "Löffel", "Regal", "Teppich", "Wecker"]}
   ```

   You see an `id`. This is your **batch number**.
6. Click **Execute** again without changing anything. You see the same `id`, and `idempotency-replayed: true` under "Response headers". No second batch was made.
7. `GET /api/status`. You see `"aiText": "PAUSED"`.
8. `GET /api/batches/{id}` with your **batch number**. You see `"FAILED": 5` and `"waitingForRetry": 5`.

**Part 2: The cards repair themselves**

9. Start the AI service in a second terminal tab:

   ```powershell
   .\.venv\Scripts\python.exe ai-service\run.py
   ```

10. Do not retry anything. Execute step 8 again from time to time. After one to three minutes you see `"PENDING_REVIEW": 5`.
11. `GET /api/status` shows `"aiText": "OK"` again.

**Part 3: The sync script**

12. `PUT /api/decks/{deckId}/anki-deck` with **deck number** 2 and this body. It makes sure that the cards go to your test deck:

    ```json
    {"ankiDeck": "Test"}
    ```

13. `POST /api/batches/{id}/approve-all` with your **batch number**. You see `"approved": 5`.
14. In the second terminal tab, stop the AI service with **Ctrl+C**. Then start the script:

    ```powershell
    .\.venv\Scripts\python.exe anki-sync\anki_sync.py
    ```

    It asks for the email and password of your account in the app. The password stays invisible while you type.
15. You see five lines such as `Added: Teller -> Test`, and the cards are in the deck "Test" in Anki.
16. Start the script again. You see `Done. 0 new cards in Anki.`

When you are done, repeat step 12 with `{"ankiDeck": "Lektion 7"}` if new cards should go there.

**If a card is still `FAILED` after three minutes**, look at `nextRetryAt` in `GET /api/cards`. You can always use `POST /api/batches/{id}/retry-all` instead of waiting.

## New words

- **Retry with backoff**: trying again after a pause that gets longer each time.
- **Jitter**: a small random extra pause, so that many cards do not come back at the same moment.
- **Circuit breaker**: works like a fuse. After too many failures it "opens" and blocks calls.
- **Closed, open, half open**: the three states of a circuit breaker. In the API they are called `OK`, `PAUSED` and `TESTING`.
- **Rate limiter**: a speed limit for calls.
- **Resilience4j**: the Java library with the circuit breaker and the rate limiter.
- **Idempotency key**: a name that the client gives to a request, so the server recognises it when it comes again.
- **Scheduled job**: a method that starts by itself at fixed times (`@Scheduled`).

## The journey of a card while the AI service is down

1. A worker takes the card and calls the AI service. It does not answer.
2. The card becomes `FAILED`. The app counts one attempt and writes down when to try again.
3. After four failed calls, the circuit opens. The next cards are not even sent. They fail at once, but this does not count as an attempt.
4. After 30 seconds, the circuit lets two test calls through. If they fail, it opens again.
5. A job looks every 5 seconds for cards whose pause is over, and puts them back in the queue.
6. The AI service is back, the test calls succeed, and the circuit closes. All cards become `PENDING_REVIEW`.

The pauses are 30 seconds, 2 minutes, 8 minutes, 32 minutes and 1 hour. After six failures, only you can start the card again.

## The files

| File | Job |
|---|---|
| `Circuits` | the three circuit breakers and the speed limit |
| `RetryPlan` | how long to wait before the next try |
| `Housekeeping` | the jobs that start by themselves |
| `GenerationService` | now also puts failed cards back in the queue |
| `IdempotentRequests` | remembers requests and their answers |
| `AnkiDelivery` | what sending directly and the sync script have in common |
| `AnkiSyncService` | the server side of the script |
| `anki-sync/anki_sync.py` | the script |
| `V5__add_reliability.sql` | the new columns and the table `idempotency_keys` |

## Design decisions

### Only failures that can get better are tried again

"The service does not answer" can be different in a minute. "The AI refused this word" will not. The AI service already says which kind it is (`retryable`), and the backend now uses that. The other cards wait for you.

### The pause is saved in the database

A simple solution would let the worker sleep and try again. But then four sleeping workers would block the whole queue, and a restart would forget everything. With `next_retry_at` in the table, nobody waits, and a restart changes nothing.

The price: a card comes back up to 5 seconds later than planned.

### Three separate circuits

Text, audio and Anki each have their own. The voices come from a different company than the texts, so a problem with the voices must not stop the texts.

A circuit opens when at least 60 % of the last 10 calls failed, but not before 4 calls. Anki gets a pause of only 10 seconds, because you are probably opening it at that moment.

### Cards that were not tried are not blamed

If the circuit is open, a card fails without a call. Counting that would use up all six attempts although nobody ever asked the AI.

### Sending to Anki is not retried automatically

Cards stay `APPROVED` if Anki is closed, and you send them when you want. Writing into your Anki in the background, hours later, would be a surprise.

### How the Idempotency-Key works

The first request writes its key into a table. The primary key of that table allows it only once, also if ten requests arrive in the same millisecond. After the work, the answer is stored next to the key.

- Same key and same request: the stored answer comes back.
- Same key while the first one is still working: `409`.
- Same key for a different request: `422`, because that is a mistake in the client.
- The first request failed: the key is free again.

Keys are deleted after 24 hours. Approving has no key, because it is already safe: a card can only become `APPROVED` once.

### The script is simple, the server decides

The script reads Anki, sends the list to the server, and adds what the server tells it. The rules for "the same word" exist only once, in Java.

If the connection breaks after a card was added, the next run finds the note in Anki and connects it. Nothing is added twice.

The script does not store your password, and it refuses addresses without `https`, except on your own computer.

### Resilience4j without its Spring Boot starter

The starter works with annotations and many settings. Here, 100 lines in `Circuits` show everything in one place. The price: there are no ready-made metrics.

## Problems that the tests found

- **A card could be forgotten.** The workers pass over rows that are locked. If a click locked a card exactly while the workers looked, nobody came back for it until the next batch. Now the job every 5 seconds also looks for such cards.
- **`failedAttempts` showed 10 instead of 0.** MapStruct used the method for "AI changes left" for every number of the card. The method now has a name and is used only where it is asked for.
- **Two clicks at the same moment could end in an error.** The app read the card first and locked it afterwards, so it worked with an old version. Now it locks first.

## The tests

There are 207 backend tests, 66 tests for the AI service and 7 for the script. The new ones cover, among others:

- a failed card repairs itself, and a hopeless card stops after the last attempt
- 30 cards while the service is down: at most 8 calls get through, and later all 30 cards are finished
- broken voices do not stop the texts
- eight requests with the same key at the same time: one batch
- your click and the automatic retry at the same moment: one AI call (repeated many times)
- the script only reads and adds

I also ran everything together with five real words and a copy of your database. I started the AI service after 12 seconds, and all five cards were finished after 75 seconds without a click. For Anki I used a stand-in, and your real Anki was unchanged.

## Left for later

- Phase 8: more tests, such as property-based and mutation tests.
- Phase 9: blocking repeated wrong passwords, and putting the app online. There, `ANKI_ENABLED=false` switches off the direct way to Anki.
- The circuits live in the memory of one backend. Several backends would each have their own.
- Unused sounds are not cleaned up yet.

## Interview questions

**Why do the pauses get longer?**
If a service is overloaded, more calls make it worse. Longer pauses give it time to recover, and short problems are still repaired quickly.

**What is the difference between a retry and a circuit breaker?**
A retry helps one card that failed. A circuit breaker protects the whole system from calling a service that is down. They work together.

**Why does the circuit breaker ignore some errors?**
If the AI refuses a word, the service itself works. Opening the circuit would stop all other words for no reason.

**How do you stop two servers from retrying the same card?**
`SELECT … FOR UPDATE SKIP LOCKED`. Each one locks the cards it takes, and the other passes over them.

**What is an idempotency key for?**
If the answer gets lost on the way, the client does not know whether the work was done. With the key it can simply ask again.

**What if the server crashes before it stores the answer?**
After five minutes, a request with the same key may do the work. The unique words per deck and the duplicate check of Anki prevent double cards.

**Why can the online server not send to Anki directly?**
Anki runs on your computer and only accepts local connections. So the computer has to ask the server, not the other way round.

## Explain it back

1. The AI service is off for one minute. What happens to the cards?
2. Why are there three circuits and not one?
3. Why is the pause stored in the database, and why does the worker not simply sleep?
4. You send the same request twice with the same key. What do you get the second time?
5. The internet breaks right after the script has added a card. What happens at the next run?
