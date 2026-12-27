# Anki Vocab AI

[![Tests](https://github.com/M-elkadeem/anki-vocab-ai/actions/workflows/tests.yml/badge.svg?branch=main)](https://github.com/M-elkadeem/anki-vocab-ai/actions/workflows/tests.yml)
![Java 21](https://img.shields.io/badge/Java-21-2b55a8)
![Spring Boot 4](https://img.shields.io/badge/Spring_Boot-4.1-2b55a8)
![Python 3.13](https://img.shields.io/badge/Python-3.13-2b55a8)
![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-2b55a8)

**Type a list of words and get finished Anki flashcards, with a meaning, an example sentence and sound. You check every card before it goes into Anki.**

I learn German with [Anki](https://apps.ankiweb.net/), and making good cards by hand is slow. This project started as one Python script. It is now a backend with a database, a login, an AI service and a web page.

![From the word to the card in Anki: type a word, the AI writes the card, approve it, send it](docs/images/demo.gif)

**Contents:** [Features](#features) · [Architecture](#architecture) · [The way of a card](#the-way-of-a-card) · [Connection to Anki](#connection-to-anki) · [How the AI is used](#how-the-ai-is-used) · [API](#api) · [Quick start](#quick-start) · [Design decisions](#design-decisions) · [Tests](#tests) · [GitHub Actions](#github-actions) · [Project structure](#project-structure) · [![Why I built this](https://img.shields.io/badge/Why_I_built_this-8957e5)](#why-i-built-this) · [Roadmap](#roadmap)

## Features

- **Many words at once:** the page answers right away, and background workers make the cards.
- **You decide:** approve, edit or reject each card. You can also tell the AI what to change, and undo it.
- **No doubles:** words that Anki already has are found before the AI is asked, so they cost nothing.
- **Spelling check:** for a misspelled word, the app suggests the right one.
- **The right level:** each deck has a level from A1 to C2, and the example sentences follow it.
- **Other languages:** each deck has its own learning language and its own language for the meanings. The page offers German, English, Arabic, Spanish, French, Italian and Turkish. I use it for German, so the others are less tested, and the colors for der, die and das are only for German.
- **Safe for your collection:** the app only adds notes. It never changes or deletes a card in Anki.
- **Repairs itself:** if the AI is not reachable, failed cards are tried again later.

![The web page with finished cards that wait for a check](docs/images/web-page.png)

## Architecture

![Web page, backend, AI service, PostgreSQL, Anki and the outside services](docs/images/architecture.svg)

The backend is the center. It owns all rules and all data. The AI service has no database and only does two things: ask an AI and make sound. So the AI provider can change without touching the backend.

| Part | Technology | Its job |
|---|---|---|
| Web page | HTML, CSS, JavaScript | Uses the same REST API as every other client. No framework and no build step |
| Backend | Java 21, Spring Boot 4, Spring Security, JPA | Login, cards, workflow, background jobs, connection to Anki |
| Database | PostgreSQL 16, Flyway | Stores users, decks, cards, their history and the sound |
| AI service | Python 3.13, FastAPI | Builds the prompt, checks the answer, makes the MP3 files |
| Anki | [AnkiConnect](https://ankiweb.net/shared/info/2055492159) | The add-on that lets the backend read decks and add notes |

**Services from outside**

| API | Used for |
|---|---|
| Claude, Gemini or OpenAI | Meaning, example sentence, article and plural. You choose one of them in `.env` |
| Google Translate voice, through [gTTS](https://pypi.org/project/gTTS/) | The sound of the word and of the sentence. No key needed |

## The way of a card

![The states of a card, from NEW to PUSHED](docs/images/card-lifecycle.svg)

A card can only move along fixed paths. For example, a rejected card cannot be sent to Anki. Every step is saved, so `GET /api/cards/{id}/history` shows what happened to a card and when. The picture leaves out a few rare paths.

## Connection to Anki

The backend talks to Anki on the same computer through the add-on AnkiConnect.

- **Choose a deck:** the page lists the real decks from Anki. It can also create a new one.
- **Find doubles:** new words are compared with the notes in all decks. "Hund" also finds "der Hund".
- **Import:** `POST /api/anki/import` copies existing cards into the app. The cards in Anki stay as they are.
- **Send:** approved cards become normal Anki notes with sound. Just before that, the app checks for doubles again.

If Anki is closed, you can still make and check cards, and send them later.

<img src="docs/images/anki-card.png" alt="A finished card in Anki with meaning, example sentence, article, plural and sound" width="600">

## How the AI is used

The AI writes the text of a card. Normal code decides every step before and after that.

1. **Ask:** the AI service sends the word, the two languages and the level. It asks for an answer in a fixed JSON format.
2. **Check:** the service checks the fields, their lengths and the word type. An answer that does not fit is not used, and the card shows the reason.
3. **Unknown words:** if a word does not exist, the AI says so and suggests the right spelling. It does not invent a card.
4. **Change:** you can write what you want, for example "a sentence about school". Requests that have nothing to do with the card are refused.
5. **Review:** nothing goes into Anki before you approve it.

<img src="docs/images/change-with-ai.png" alt="A card, and the field where you tell the AI what to change" width="600">

## API

The backend has 34 endpoints. Swagger UI shows and tries all of them at `/swagger-ui.html`.

![Swagger UI with the endpoints of the backend](docs/images/api.png)

| Group | Examples |
|---|---|
| Login | `POST /api/auth/register`, `POST /api/auth/login` |
| Decks and collections | `GET /api/decks`, `POST /api/decks/{deckId}/approve-all`, `POST /api/decks/{deckId}/send-to-anki` |
| Batches | `POST /api/batches`, `GET /api/batches/{id}` |
| Cards | `GET /api/cards`, `PATCH /api/cards/{id}`, `POST /api/cards/{id}/ask-ai`, `POST /api/cards/{id}/undo` |
| Anki | `GET /api/anki/decks`, `POST /api/anki/import` |
| Status | `GET /api/status` |

Example: submit two words.

```http
POST /api/batches
Authorization: Bearer <token>
Idempotency-Key: 7f3c-example
Content-Type: application/json

{"deckId": 1, "words": ["Leuchtturm", "Hund"]}
```

```json
{
  "id": 12,
  "deckId": 1,
  "createdCards": 1,
  "skippedWords": [],
  "alreadyInAnki": [{"word": "Hund", "ankiWord": "der Hund", "ankiDeck": "Lektion 7"}],
  "ankiChecked": true
}
```

<details>
<summary>Show a picture of all endpoints</summary>

![All 34 endpoints in Swagger UI](docs/images/api-all.png)

</details>

## Quick start

You need [Docker Desktop](https://www.docker.com/products/docker-desktop/), [Anki](https://apps.ankiweb.net/) with the add-on AnkiConnect (code `2055492159`), and an API key for Claude, Gemini or OpenAI. I built and tested it on Windows 11.

1. Get the code:

   ```
   git clone https://github.com/M-elkadeem/anki-vocab-ai.git
   cd anki-vocab-ai
   ```

2. Copy `.env.example` to `.env`. Set your own `DB_PASSWORD` and `JWT_SECRET`. The file explains how to make a secret.
3. Write your API key into a new file `api_key.txt`. For Gemini or OpenAI, also add `AI_PROVIDER=gemini` or `AI_PROVIDER=openai` to `.env`.
4. Open Anki and start everything:

   ```
   docker compose up -d --wait
   ```

5. Open <http://localhost:8081> and create an account.

`docker compose stop` stops it. Git ignores `.env` and `api_key.txt`, so your secrets stay on your computer.

<details>
<summary>Start the backend from an IDE</summary>

Start only the database and the AI service with `docker compose up -d db ai-service`. Then run `BackendApplication` in the IDE. It needs JDK 21 and reads the same `.env`.

</details>

## Design decisions

### Doing the work once, also when things happen at the same time

| Problem | Solution |
|---|---|
| Two workers take the same card | Workers get jobs with `FOR UPDATE SKIP LOCKED`, so each card goes to one worker |
| The same card is changed in two windows | Optimistic locking with a version number. The second change gets `409 Conflict` |
| A request is sent twice | With an `Idempotency-Key`, the second one gets the first answer again |
| The same word is submitted twice at once | A lock on the deck, and only one card is made |

### When another service is down

- **Retry:** a failed card is tried again after 30 seconds, then with longer pauses of up to one hour. After six failures, it waits for you.
- **Circuit breaker:** after several failures in a row, the backend stops calling that service for a while.
- **Rate limit:** at most five AI calls start per second.
- **Nothing gets lost:** the jobs are rows in the database. After a restart, the workers go on.

### Security

- Passwords are hashed with BCrypt, and requests use signed JWTs.
- Users only see their own data. A card of somebody else answers `404`, as if it did not exist.
- The page is protected against foreign scripts by a Content-Security-Policy.
- In Docker, all ports are open to your own computer only.
- The AI key is given to one container as a secret. It is not in an image or in Git.

### Why the jobs are in PostgreSQL

RabbitMQ or Kafka would be one more service to run. For this size, a table with `SKIP LOCKED` is enough, and the card and its job are always saved together.

## Tests

| What | Result |
|---|---|
| Backend | 369 tests |
| AI service and sync script | 78 tests |
| Mutation testing of the core classes | 310 of 314 planted mistakes found (99 %) |

- **Real database:** [Testcontainers](https://testcontainers.com/) starts PostgreSQL for the tests.
- **Concurrency:** requests run at the same moment, and most of these tests repeat ten times.
- **Failing services:** WireMock and small stand-ins play the AI service and Anki, also with errors and slow answers.
- **Random input:** jqwik tries many random texts to find special cases.
- **Mutation testing:** [PIT](https://pitest.org/) plants small mistakes in the code and checks whether a test notices them. Below 95 %, the build fails.

![The report of the mutation tests](docs/images/mutation-tests.png)

Run them yourself (Docker has to be running, and on Windows the command is `mvnw.cmd`):

```
cd backend
./mvnw verify -Pmutation
```

## GitHub Actions

After each push, GitHub runs three jobs. No real AI key is used there.

| Job | What it checks |
|---|---|
| Backend (Java) | All backend tests with a real PostgreSQL, and then the mutation tests |
| AI service and Anki script (Python) | All Python tests, with a stand-in for the AI |
| Start everything with Docker | Builds and starts the whole system on an empty computer, opens the page and creates an account |

<img src="docs/images/github-actions.png" alt="Three green jobs in GitHub Actions" width="300">

## Project structure

```
backend/              Spring Boot: API, workflow, workers, connection to Anki
  src/main/resources/
    db/migration/     the database, step by step (Flyway)
    static/           the web page
ai-service/           FastAPI: texts from the AI, and sound
anki-sync/            optional script for a backend that runs on another computer
.github/workflows/    the tests after each push
docs/                 more about the project, and the pictures
docker-compose.yml    starts everything
anki_vocab_adder.py   the first version of this project
```

The packages, the database, the reasons for each technology and the order of the work are in [docs/project-structure.md](docs/project-structure.md).

<details>
<summary>The first version: one Python script</summary>

`anki_vocab_adder.py` still works alone, without Docker and a database. It opens a small window, takes your words and adds the cards to Anki without a review.

```
pip install requests gTTS
python anki_vocab_adder.py
```

It reads the same `api_key.txt`. You choose the AI with `PROVIDER` at the top of the file.

</details>

## Why I built this

> [!IMPORTANT]
> I built this project to deepen my backend skills and to work hands-on with the topics that matter in real systems.
>
> The idea is simple: turn words into flashcards. One small script could do that, and my first version was exactly that. But a script doesn't make you think about what happens when two requests arrive at the same moment, when the AI service goes down, or when one user tries to open another user's data.
>
> Those were the problems I wanted to work on, so I made the project more complex on purpose. Because the idea is easy to understand, I could put my energy into the engineering: security, data modelling, background jobs, concurrency, handling failures, testing, Docker and CI. Each layer gave me a reason to use a topic in practice, not just read about it.
>
> I worked from my own plan and built it layer by layer, using AI as a tool along the way. Next, I want to apply the same ideas to larger systems that scale to many users.

## Roadmap

- [ ] A second AI that checks each card before you see it
- [ ] Automatic tests of the web page in a real browser
- [ ] Monitoring with metrics and request ids
- [ ] Refresh tokens, so that a login can be taken back

## License

Personal project. Use and adapt it as you like.
