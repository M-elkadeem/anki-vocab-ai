# Project structure and plan

This file shows how the project is organized, how a word travels through it, and in which order it was built. For the features, the pictures and the start guide, see the [README](../README.md).

## Goal

Turn a list of words into good Anki flashcards, without typing each card by hand, and without losing control: a person checks every card before it goes into Anki.

This leads to four rules:

1. Nothing goes into Anki without an approval.
2. Existing cards in Anki are never changed or deleted.
3. The same work is never done twice, also when two requests arrive at the same moment.
4. If another service is down, no word gets lost.

## Folders

```
anki-vocab-ai/
├── backend/                     Spring Boot, Java 21
│   ├── Dockerfile
│   └── src/
│       ├── main/java/com/ankivocab/
│       │   ├── controller/      REST endpoints
│       │   ├── service/         the rules: workflow, review, jobs, Anki
│       │   ├── repository/      database access
│       │   ├── entity/          tables as Java classes, and the card states
│       │   ├── client/          calls to the AI service and to Anki
│       │   ├── security/        login tokens and sound links
│       │   ├── dto/             what the API receives and returns
│       │   ├── mapper/          from entities to DTOs
│       │   ├── exception/       errors, and how the API answers them
│       │   └── config/          security rules and Swagger
│       ├── main/resources/
│       │   ├── application.yml  settings
│       │   ├── db/migration/    database changes, V1 to V5
│       │   └── static/          the web page
│       └── test/                tests, in the same packages
├── ai-service/                  FastAPI, Python 3.13
│   ├── app/                     prompts, providers, checks, sound
│   └── tests/
├── anki-sync/                   script for a backend on another computer
├── docs/
├── .github/workflows/tests.yml  tests after each push
├── docker-compose.yml           starts database, AI service and backend
└── anki_vocab_adder.py          the first version, one Python script
```

Inside the backend, a request goes in one direction: **controller → service → repository**. A controller contains no rules, and a repository contains no decisions.

## How the parts work together

| Step | What happens | Where |
|---|---|---|
| 1 | The page sends the words to `POST /api/batches` | `static/app.js` |
| 2 | Words that the deck or Anki already has are left out | `BatchService`, `WordMatcher` |
| 3 | Each new word is saved as a card with the state `NEW`, and the page gets its answer | `BatchService` |
| 4 | A background worker takes the next card | `GenerationWorkers` |
| 5 | The AI service returns the text and makes the sound | `GenerationService`, `ai-service/` |
| 6 | The card waits in `PENDING_REVIEW` | `CardWorkflow` |
| 7 | The user edits, approves or rejects it | `CardEditService`, `CardReviewService` |
| 8 | Approved cards become notes in Anki | `AnkiPushService`, `AnkiClient` |

If step 5 fails, the card becomes `FAILED` and is tried again later (`RetryPlan`). The picture of all states is in the [README](../README.md#the-way-of-a-card).

## Database

| Table | What it stores |
|---|---|
| `users` | accounts with hashed passwords |
| `collections`, `decks` | the decks, their languages, level and deck in Anki |
| `batches` | one row for each submitted list of words |
| `cards` | the words, texts, states and the next try |
| `card_status_history` | each change of a state, with the time |
| `card_snapshots` | the text before the last change, for undo |
| `audio_clips` | the MP3 files |
| `idempotency_keys` | requests that were already answered |

Only Flyway changes the tables. Each change is a new file in `db/migration/`, and old files stay as they are.

## Why these technologies

| Choice | Reason | The other option |
|---|---|---|
| Spring Boot for the backend | Login, database, validation and tests fit together well | More Python: one language less, but more parts to connect by hand |
| A separate AI service in Python | The library for the sound is written in Python, and prompts change more often than the rules | Everything in Java: one program less to start |
| PostgreSQL | Real relations, constraints, and row locks for the background jobs | SQLite: simpler, but weaker when many things happen at once |
| Jobs in the database | The card and its job are saved together, and nothing else has to run | RabbitMQ or Kafka: better for very many jobs |
| JWT for the login | Every client can use it, and the server stores no sessions | Sessions: easier to end from the server |
| Plain JavaScript for the page | One screen needs no framework and no build step | React: better for many screens |
| Docker Compose | One command starts everything with the same versions | Installing and starting each part by hand |

## Order of the work

Each phase was finished and tested before the next one started. Since phase 3, each one came into `main` through its own branch and pull request, and phase 7 through two.

| Phase | Result |
|---|---|
| 1. Setup | Spring Boot project, PostgreSQL in Docker, first migration, health check |
| 2. Database model | Tables, entities and repositories |
| 3. REST API | Collections, decks, batches and cards, with validation and Swagger |
| 4. Login | Registration, JWT, and each user sees only their own data |
| 5. AI service | Texts and sound from Python, called by background workers |
| 6. Workflow | Card states, review, edit, undo and history |
| 7. Anki and reliability | Deck list, doubles, import and sending. Then retries, circuit breaker, idempotency and the sync script |
| 8. Tests | Tests for concurrency, failing services and random input, and mutation testing |
| Web page | The whole path in the browser |
| 9. Start and checks | One command to start, and GitHub Actions |

## Workflow for a change

1. Update `main` and create a branch.
2. Write the change together with its tests. A database change is a new migration file.
3. Run the tests: `./mvnw verify -Pmutation` in `backend/`, and `python -m pytest ai-service anki-sync` in the main folder.
4. Push the branch. GitHub Actions runs all tests and starts the whole system once.
5. Open a pull request, and merge it when all jobs are green.

The next ideas are in the [roadmap](../README.md#roadmap).
