# Phase 3: The REST API

## What exists now

| Method and path | What it does | Success |
|---|---|---|
| `POST /api/collections` | create a collection | 201 |
| `GET /api/collections` | list your collections | 200 |
| `POST /api/decks` | create a deck, with or without a collection | 201 |
| `GET /api/decks` | list your decks | 200 |
| `POST /api/batches` | submit up to 100 words to a deck | 202 |
| `GET /api/batches/{id}` | progress of a batch, counted per status | 200 |
| `GET /api/cards` | list cards, filtered by `status` and `deckId`, in pages | 200 |
| `GET /api/cards/{id}` | show one card | 200 |
| `PATCH /api/cards/{id}` | edit a card before it is approved | 200 |

Swagger UI, a web page to try all of this, is at <http://localhost:8081/swagger-ui.html>.

**Not there yet:** new cards stay at `NEW` without a meaning, because the AI arrives in Phases 5 and 6. There is no login either. Until Phase 4, every request acts as one test user, `test@example.com`.

## REST in short

An API lets programs talk to each other. In a **REST** API:

- A URL names a **thing**: `/api/cards/7`. It contains nouns, not verbs.
- The HTTP **method** says what to do with it: `GET` reads, `POST` creates, `PATCH` changes a part, `PUT` replaces, `DELETE` removes.
- The **status code** says how it went.
- The server is **stateless**: each request carries everything needed to answer it.

| Code | Meaning | When you see it here |
|---|---|---|
| 200 | OK | reading or editing |
| 201 | Created | a new collection or deck |
| 202 | Accepted | a batch, because the real work will happen later |
| 400 | Bad Request | the input is wrong |
| 404 | Not Found | it does not exist or is not yours |
| 409 | Conflict | valid input that does not fit the current data |
| 500 | Server Error | a bug on our side |

## The journey of a request

```
Client ─► Controller ─► Service ─► Repository ─► PostgreSQL
             HTTP        rules       queries
```

Example: `POST /api/batches` with `{"deckId": 1, "words": ["Haus", "Haus", "Hund"]}`.

1. Tomcat receives the request, and Spring's `DispatcherServlet` finds `BatchController.create`.
2. **Jackson** turns the JSON into a `CreateBatchRequest`.
3. `@Valid` checks the rules. If one fails, the method is never called.
4. The controller calls `BatchService.create`, where a **transaction** starts.
5. The service finds the deck of the current user, removes repeated words, skips words that the deck has, and saves the batch, the cards and the first history rows.
6. The transaction commits. If anything had failed, nothing would be saved.
7. The controller answers `202` with a `Location` header that points to the progress URL.

**Why three layers?** Each has one job. The controller knows HTTP but no rules. The service knows the rules but no HTTP. The repository knows the database. The service can later be called by the background job in Phase 6 without any HTTP.

## The concepts

### DTOs

A **DTO** (data transfer object) is the shape of the JSON. Entities are never returned directly, because:

- An entity may contain secrets. `User` has a password hash.
- Lazy relations fail or load too much when they are turned into JSON.
- Renaming a column would break every client.
- Accepting an entity as input would let a client set fields such as `status` or `user`. This attack is called **mass assignment**.

The DTOs are Java **records**: short, immutable classes for data.

### MapStruct

`ApiMapper` is only an interface. MapStruct writes the copying code during compilation, so there is no slow reflection at runtime. With `unmappedTargetPolicy = ERROR`, the build fails if a response field has no source.

### Bean Validation

Rules are annotations on the request fields, such as `@NotNull`, `@Size(max = 100)` and `@Pattern`. `@Valid` in the controller switches them on. The database still has its own rules. Validation gives helpful messages, and the database gives the guarantee.

### One error format

`ApiExceptionHandler` is a `@RestControllerAdvice`: one place that catches exceptions from all controllers. It answers in the standard `ProblemDetail` format (RFC 9457, which replaced RFC 7807):

```json
{
  "status": 400,
  "title": "Bad Request",
  "detail": "Some fields are not valid",
  "instance": "/api/decks",
  "errors": [{"field": "name", "message": "must contain text"}]
}
```

For unexpected errors, the client only sees "Something went wrong", and the details go to the log. Stack traces tell attackers how the system works.

### Transactions

`@Transactional` means all or nothing. If the tenth card fails, the first nine and the batch are undone. `readOnly = true` on reads lets Hibernate skip looking for changes.

Spring does this with a **proxy**: an object wrapped around the service that starts and ends the transaction. So a method that calls another method of the same class bypasses the proxy, and the second method's `@Transactional` has no effect.

### Editing with a version

Each card in a response has a `version`. The client sends it back with the edit. If the card changed in between, the versions differ and the answer is `409`. There are two checks:

- The service compares the version from the client. This catches an edit based on an old screen.
- `@Version` in the entity catches two requests in the same instant.

In a `PATCH`, a field that is left out stays as it is, and an empty text clears it.

### Two identical batches at once

Both requests may check for existing words before either has saved. The unique constraint in the database then stops one of them, and it gets a `409` with "Please try again". Tested with four identical batches at the same moment: each word was created once.

### Pagination

`GET /api/cards` returns 20 cards by default and at most 100, plus the total. The limit protects the server from a request for everything at once. The first page is number 0.

### The temporary user

Services ask a small interface, `CurrentUser`, who is calling. Today `TemporaryCurrentUser` always returns the test user. In Phase 4, another class will read the user from the login token, and the services will not change. This is **dependency inversion**: depend on an interface, not on one implementation.

## Try it in Swagger

1. Start the database (`docker compose up -d --wait db`) and run `BackendApplication` in IntelliJ.
2. Open <http://localhost:8081/swagger-ui.html>.
3. Open **POST /api/collections**, click **Try it out**, then **Execute**. Note the `id` in the response.
4. Do the same with **POST /api/decks**. Put that id in `collectionId`, or remove the line for a deck without a collection.
5. In **POST /api/batches**, enter the deck's `id` in `deckId` and execute. The code is 202.
6. In **GET /api/cards**, clear the filters you don't need and execute. Your words have the status `NEW`.
7. In **PATCH /api/cards/{id}**, enter a card id and a meaning. Execute the same request again: the second answer is 409, because the version is now 1.

## See the rows in pgAdmin

1. Open **Anki Docker > Databases > ankivocab > Schemas > public > Tables**.
2. Right-click `cards` and choose **View/Edit Data > All Rows**.
3. After another request, press **F5** in the data tab to reload.

This query shows cards with their deck and collection (right-click the database, **Query Tool**):

```sql
SELECT c.id, c.word, c.meaning, c.status, d.name AS deck, co.name AS collection
FROM cards c
JOIN decks d ON d.id = c.deck_id
LEFT JOIN collections co ON co.id = d.collection_id
ORDER BY c.id;
```

`LEFT JOIN` keeps cards whose deck has no collection.

Gaps in the ids are normal. PostgreSQL does not reuse an id when an insert fails.

## The tests

`ApiTest` sends requests through the whole application to a real PostgreSQL. It covers every endpoint, each error type, the edit rules for all eight statuses, and a second user whose data must stay invisible. With the earlier phases there are 56 tests.

## Interview questions

**What is the difference between 400, 404 and 409?**
400: the request itself is wrong. 404: the thing does not exist. 409: the request is fine but conflicts with the current state, such as a duplicate name or an old version.

**Why does another user's card return 404 and not 403?**
403 would confirm that the card exists. 404 reveals nothing.

**Why 202 for a batch?**
The server accepted the work but has not finished it. From Phase 6 on, the cards are filled in the background, and the client follows the progress at the URL in `Location`.

**PUT or PATCH?**
PUT replaces the whole resource. PATCH changes only the given fields.

**What does idempotent mean?**
Doing it twice has the same effect as doing it once. GET, PUT and DELETE are idempotent, POST is not. Phase 7 adds idempotency keys to the batch endpoint.

**Why not return entities?**
It couples the API to the database, can leak data, causes lazy loading problems and allows mass assignment.

**Where do you put business logic, and why?**
In the service layer. It can be tested and reused without HTTP, and it is the right size for a transaction.

**How do you handle errors in one place?**
With a `@RestControllerAdvice` that maps exceptions to `ProblemDetail` responses.

**Why does `@Transactional` sometimes not work?**
Because Spring uses a proxy. Calls inside the same class do not pass through it, and by default only unchecked exceptions cause a rollback.

**What is the difference between `@Controller` and `@RestController`?**
`@RestController` is `@Controller` plus `@ResponseBody`: return values become JSON, not the name of a web page.

## Explain it back

1. Follow `POST /api/batches` from the client to the database. Which class does what?
2. Why are there DTOs when the entities already have the same fields?
3. Someone edits a card with an old version. What happens, and why is that good?
