# Phase 8: Strong tests

## What exists now

No new buttons in this phase. The app does the same as before, but you can trust it more.

| | Before | Now |
|---|---|---|
| Backend tests | 207 | 359 |
| Python tests (AI service and sync script) | 73 | 78 |
| Planted mistakes that the tests notice (PIT) | not measured | 299 of 303 (99 %) |

The PIT number is about 12 classes with the most important rules, not about the whole app. The rest is covered by the tests with a real database, which are too slow for PIT.

### Three bugs that the new tests found

1. **Two batches at the same moment.** If two batches for the same deck contained the same word, one of them failed completely, and its other words were lost too. Now the second one waits for a moment and only skips the word that exists already.
2. **`[sound:` in a text.** If a word or a meaning contained this text, Anki would have treated it as a sound file, and the text would have disappeared from the card. Now it is shown as normal text.
3. **Invisible characters from the AI.** The AI can answer with the character U+0000. PostgreSQL cannot store it, so the card would have failed again and again, and each time you would have paid for it. Now such characters are removed.

## Try it on Windows with IntelliJ

This needs Docker Desktop, but not Anki, not the AI service and no AI credit. It takes about three to five minutes.

1. Open Docker Desktop and wait until it is ready.
2. In the IntelliJ terminal (**Alt+F12**):

   ```powershell
   cd backend
   ```

   ```powershell
   .\mvnw.cmd verify -Pmutation
   ```

   A lot of text appears, also red words such as `WARN` and `ERROR`. That is normal, because many tests cause errors on purpose. Only the end counts:

   - `Tests run: 359, Failures: 0, Errors: 0`
   - `Generated 303 mutations Killed 299 (99%)`
   - `BUILD SUCCESS`

3. Open the report in the browser:

   ```powershell
   start target\pit-reports\index.html
   ```

4. Click `com.ankivocab.service`, then `WordMatcher.java`. Green lines are tested. Click a number at the left side to see which mistakes PIT planted there. `KILLED` means that a test noticed the mistake.

For the Python tests, go back with `cd ..` and run:

```powershell
.\.venv\Scripts\python.exe -m pytest ai-service anki-sync
```

You see `78 passed`.

If you only want the normal tests, without PIT, use `.\mvnw.cmd test` in the folder `backend`. That takes about one minute.

## New words

- **Unit test**: tests one class alone. It takes milliseconds.
- **Integration test**: tests many parts together, here with a real PostgreSQL in Docker.
- **Mock**: a stand-in for another class. The test decides what it answers. The library is called Mockito.
- **WireMock**: a stand-in for a whole web server.
- **Property-based test**: a rule that must hold for every input. The computer invents the inputs. The library is called jqwik.
- **Shrinking**: after a failure, jqwik looks for the smallest input that still fails.
- **Mutation test**: plants small mistakes in the code and checks whether a test notices. The tool is called PIT.
- **Mutant**: one copy of the code with one planted mistake. It is *killed* if a test fails, and it *survives* if all tests stay green.
- **Equivalent mutant**: a planted change that makes no difference, so no test can notice it.
- **Barrier**: holds all threads until the last one is ready, so that they really start together.

## jqwik from zero

A normal test has one example:

```java
assertThat(WordNormalizer.normalize("  guten \t  Tag")).isEqualTo("guten Tag");
```

It proves that this one text works. But what about texts that nobody thought of?

A property has no example. It has a rule:

```java
@Property
void normalizingTwiceChangesNothing(@ForAll String word) {
    String once = WordNormalizer.normalize(word);
    assertThat(WordNormalizer.normalize(once)).isEqualTo(once);
}
```

Read it like this: "For all texts `word`: normalizing twice gives the same as normalizing once." jqwik calls this method 1,000 times with random texts, also with empty ones and with strange characters.

**The hard part is finding a rule.** You cannot write the expected result, because you do not know the input. These kinds of rules help:

| Kind of rule | Example in this project |
|---|---|
| Doing it twice changes nothing | normalizing a word |
| There and back gives the same | write a card for Anki, then read it back |
| The order does not matter | if front A finds word B, then front B finds word A |
| Something never happens | a card that was sent never changes its status again |
| The result stays inside limits | no pause is longer than the longest pause plus 20 % |

**How it found bug 2.** The rule was "there and back gives the same". jqwik reported (shortened):

```
Original Sample
  word: "\<br>[sound:x.mp3]&lt;"
Shrunk Sample
  word: "[sound:"
```

The first input was long and confusing. jqwik made it shorter as long as it still failed. The result shows exactly what the problem is.

**Random clicks.** `CardWorkflowPropertyTest` uses random *lists of moves*, as if somebody clicked every button in any order. After each list it checks: only approved cards were sent, only reviewed cards were approved, and the history has no gap.

## PIT from zero

A green test does not have to be a good test. This one would always be green:

```java
@Test
void retry() {
    plan.pauseAfter(6);   // and no assertThat
}
```

It runs the code, so a tool that measures *coverage* is happy. But it would not notice any mistake.

PIT tests the tests. It takes your code and plants a mistake, for example here:

```java
if (failures >= properties.maxAttempts()) {    // your code
if (failures >  properties.maxAttempts()) {    // the mutant: one attempt too many
```

Then it runs the tests that use this line.

- A test fails: the mutant is **killed**. Good, a real mistake like this would be noticed.
- All tests are green: the mutant **survived**. A test is missing.

PIT did this 303 times. The first run had 298. The survivors showed me missing tests, for example: nobody checked the notes that `AnkiClient.notesInDeck` returns. Now there are tests for these cases.

**Why not 100 %?** The last four are equivalent mutants. An example from `GenerationService`:

```java
reason.length() <= 500 ? reason : reason.substring(0, 500)
reason.length() <  500 ? reason : reason.substring(0, 500)   // the mutant
```

They differ only for exactly 500 characters. And there, `substring(0, 500)` returns the whole text, so the result is the same. No test can see a difference.

The build fails if the result falls below 95 %.

## The files

| File | What it tests |
|---|---|
| `client/AiServiceClientTest`, `client/AnkiClientTest` | slow, broken, empty and missing answers (WireMock) |
| `controller/ConcurrencyTest` | up to twelve requests at the same moment |
| `security/AccessTest` | every endpoint without a token and with another user's token |
| `*PropertyTest` | rules with random inputs (jqwik) |
| `service/CardReviewServiceTest`, `CardEditServiceTest`, `GenerationServiceTest` | the core rules without a database (Mockito) |
| `pom.xml`, profile `mutation` | the settings of PIT |

## Design decisions

### WireMock next to my own fake servers

`FakeAnki` and `FakeAiService` behave like the real programs, which is good for whole stories. WireMock is good for things that a real program never does on purpose, such as cutting the connection in the middle of an answer. The price: there are two ways to fake a service.

### The access test asks Spring for the list

`LoginTest` has a list of endpoints that I wrote by hand. If somebody adds an endpoint and forgets the list, nobody notices. `AccessTest` gets the list from Spring itself, so a new endpoint is checked automatically.

It expects `404` and not `403`. With `403`, another user would learn that the number exists.

### A lock on the deck

To repair bug 1, the app locks the row of the deck while it saves a batch. Then it looks again which words exist.

Another way is to try, fail, and try again. That needs more code, and two batches with the same words in a different order could block each other. The price of the lock: two batches for the *same* deck are saved one after the other. This takes milliseconds.

### PIT only runs with the fast tests

A test with Spring and a database needs seconds to start. With 303 mutants, PIT would need a very long time. So the core rules got fast tests with mocks.

To check the slow tests too, I broke two things by hand: I switched off the check of the owner, and then the lock on the deck. `AccessTest` and `ConcurrencyTest` noticed it.

PIT uses only two threads and 300 MB for each one, because your PC ran out of memory once.

### jqwik 1.9.3 and not the newest version

Since version 1.10, the author of jqwik does not want AI coding agents to use the library, and it prints a message about that in the test output. Version 1.9.3 is the last one before this rule. It is under a normal open source licence and works with JUnit 6. It will not get updates, but it is only used in tests and is not part of the app.

## Left for later

- Phase 9: GitHub runs these tests by itself for every pull request (GitHub Actions).
- Also Phase 9: blocking somebody who tries many wrong passwords. No test can help there, because the feature does not exist yet.
- Load tests with hundreds of users.

## Interview questions

**What is the difference between code coverage and mutation testing?**
Coverage shows which lines ran during the tests. Mutation testing shows whether the tests would notice a mistake there. A test without any check can have 100 % coverage.

**What is an equivalent mutant?**
A planted change that does not change the behaviour. No test can kill it, so 100 % is often not possible and not a sensible goal.

**When is property-based testing useful?**
If there is a general rule and many possible inputs, for example for text, parsing, calculations and state machines. For a single business case, a normal example is easier to read.

**Are random tests not unreliable?**
They can find a new problem on any day, and that is their purpose. jqwik prints the input and the seed, so the failure can be repeated exactly.

**How do you test race conditions?**
Start all requests at the same moment with a barrier, repeat the test, and check the end result: one card in Anki, one entry in the history. Then remove the protection once, to see whether the test really fails.

**Why both unit and integration tests?**
Unit tests are fast and show the exact place of a mistake. Integration tests find problems between the parts, such as a missing lock in the database.

**Why Testcontainers and not a database in memory?**
Locks such as `FOR UPDATE SKIP LOCKED` work differently in other databases. The tests should use the same PostgreSQL as the app.

## Explain it back

1. What does it mean if a mutant survives?
2. Why does jqwik show you a shorter input than the one that failed first?
3. Write a rule (not an example) for "the skipped words of a batch".
4. Two batches with "Haus" arrive at the same moment. What happens now, step by step?
5. Why does the app answer `404` if you ask for somebody else's card?
