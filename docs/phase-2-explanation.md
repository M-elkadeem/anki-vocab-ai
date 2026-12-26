# Phase 2: The database model

## What exists now

- Six tables, created by the migration `V2__create_core_tables.sql`.
- One Java class (an **entity**) per table, in `com.ankivocab.entity`.
- One **repository** per table, in `com.ankivocab.repository`, for reading and saving.
- 18 new tests, 15 of them against a real PostgreSQL. With Phase 1 there are 21.

The tables are empty. Phase 3 adds the API that fills them.

## The tables

```
users ──< collections
users ──< decks >── collections      (a deck's collection is optional)
decks ──< batches ──< cards >── decks
cards ──< card_status_history
```

`──<` means "has many".

| Table | One row is | Example |
|---|---|---|
| `users` | a person with a login | anna@example.com |
| `collections` | a group of decks | German book A1 |
| `decks` | a deck and its language settings | Lektion 7, `de` to `en`, A1 |
| `batches` | one list of words submitted together | the 10 words from tonight |
| `cards` | one word | Haus, house, "Das Haus ist groß." |
| `card_status_history` | one status change of a card | GENERATED to PENDING_REVIEW |

## Database basics

- **Primary key** (`id`): the unique number of a row. PostgreSQL generates it.
- **Foreign key** (`deck_id` in `cards`): points to a row in another table. The database refuses a card whose deck does not exist.
- **One-to-many**: one deck has many cards. The link is stored on the "many" side, so `cards` has a `deck_id`.
- **Constraint**: a rule the database checks on every write.
- **Index**: a sorted lookup structure, like the index of a book. It makes reads faster and writes slightly slower. PostgreSQL creates one for primary keys and unique constraints, but not for foreign keys, so the migration adds those.

## The rules in the database

| Rule | How |
|---|---|
| A word appears once per deck | `UNIQUE (user_id, deck_id, normalized_word)` |
| A collection name appears once per user | `UNIQUE (user_id, name)` |
| A deck name appears once per collection | `UNIQUE (collection_id, name)` |
| Status and level have fixed values | `CHECK (... IN (...))` |
| A card, its batch, its deck and its user belong together | composite foreign keys |
| Deleting a collection keeps its decks | `ON DELETE SET NULL (collection_id)` |

**Why put rules in the database when Java can check them?** Two requests can arrive at the same moment. Both ask "does Haus exist?", both hear "no", and both insert it. This is a **race condition**. The unique constraint is checked by the database itself, so one of the two inserts fails. Java checks give friendly messages, and the database gives the guarantee.

### Composite foreign keys

`decks` has a foreign key on the pair `(collection_id, user_id)`. The pair must exist in `collections`, so a deck can only join a collection of the same user. A bug in the Java code cannot mix the data of two users.

### Deck names without a collection

In SQL, `NULL` means "unknown", and two unknown values are not considered equal. So `UNIQUE (collection_id, name)` does not apply to decks without a collection, and two of them may share a name. This is intended: if you delete a collection and one of its decks has the same name as an ungrouped deck, the delete still works and both decks stay.

## What `normalized_word` does

`word` is what the user typed. `normalized_word` is the version used for comparing:

- Spaces at the ends are removed and repeated spaces become one.
- Characters such as `ü` can be stored in two ways in Unicode. Both become the same form (NFC).
- **Upper and lower case are kept**, because in German *Essen* (food) and *essen* (to eat) are different words. The cost is that `haus` and `Haus` count as two words. The review step lets you reject the wrong one.

## JPA, Hibernate and Spring Data

Three names that are easy to mix up:

- **JPA** (Jakarta Persistence) is a specification: the annotations and rules.
- **Hibernate** is the library that implements it and generates the SQL.
- **Spring Data JPA** sits on top and writes the repositories for you.

Together they are an **ORM** (object-relational mapping): a row becomes a Java object and back.

### An entity, line by line

```java
@Entity                                  // this class is stored in a table
@Table(name = "cards")                   // this table
public class Card {

    @Id                                  // the primary key
    @GeneratedValue(strategy = GenerationType.IDENTITY)   // the database generates it
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)  // many cards, one deck
    @JoinColumn(name = "deck_id", nullable = false, updatable = false)
    private Deck deck;

    @Enumerated(EnumType.STRING)         // store "APPROVED", not 4
    private CardStatus status;

    @Version                             // optimistic locking
    private long version;
}
```

- **`EnumType.STRING`**: the default stores the position of the value. If somebody adds a status in the middle, all old rows change their meaning. Text is safe and readable.
- **`FetchType.LAZY`**: loading a card does not load its deck until you use it. The default for `@ManyToOne` is `EAGER`, which loads it every time.
- **Protected empty constructor**: Hibernate needs it to create objects. The public constructor is for our code and asks for everything a valid card needs.
- **No setters for most fields**: a card never moves to another deck, so there is no method for it.

### Entity states

- **New**: created with `new`, not in the database.
- **Managed**: loaded or saved inside a transaction. Hibernate watches it and writes changes by itself. This is called **dirty checking**.
- **Detached**: the transaction is over, so Hibernate no longer watches it.
- **Removed**: marked for deletion.

### Repositories

```java
public interface DeckRepository extends JpaRepository<Deck, Long> {
    List<Deck> findByUserIdOrderByName(Long userId);
}
```

There is no implementation to write. Spring creates one at startup and builds the query from the method name. `JpaRepository` already has `save`, `findById`, `delete` and more.

For longer queries, `@Query` contains **JPQL**. It looks like SQL but uses class and field names (`Card c`, `c.status`).

Methods such as `findByIdAndUserId` always include the owner. In Phase 4 this means another user's card is simply "not found".

### Pagination

`search` takes a `Pageable` (page number, size, sorting) and returns a `Page` with the rows and the total count. Without it, a user with 5,000 cards would load all of them at once.

## Optimistic locking

Two browser tabs open the same card, version 3. Tab A saves. Tab B, with the old copy, saves too. Without protection, B silently overwrites A. This is called a **lost update**.

With `@Version`, Hibernate runs:

```sql
UPDATE cards SET meaning = ?, version = 4 WHERE id = ? AND version = 3
```

A succeeds and the version becomes 4. B's update finds no row with version 3, so Hibernate throws an exception. In the API this will become `409 Conflict`.

It is called **optimistic** because it assumes conflicts are rare and only checks when saving. **Pessimistic** locking blocks the row in advance (`SELECT ... FOR UPDATE`). It fits when conflicts are common.

## The tests

`@DataJpaTest` starts only the database part of the application. Testcontainers supplies a temporary PostgreSQL, Flyway creates the tables, and each test is rolled back at the end.

The tests cover saving and loading, each rule in the table above, the lost update, filtering and paging, and keeping one user's cards hidden from another. One test saves every Java status, so the Java enum cannot contain a value that the SQL check rejects.

## Look at the tables in pgAdmin

pgAdmin 4 is already on this PC, because it came with PostgreSQL 18.

1. Start the database: `docker compose up -d --wait db`.
2. Open **pgAdmin 4** from the Start menu. If it asks for a master password, that is pgAdmin's own password.
3. Right-click **Servers** and choose **Register > Server**.
4. On the **General** tab, enter the name `Anki Docker`.
5. On the **Connection** tab, enter:
   - Host name/address: `localhost`
   - Port: `5433` (not 5432, which is the Windows PostgreSQL)
   - Maintenance database: `ankivocab`
   - Username: `ankivocab`
   - Password: the value of `DB_PASSWORD` in the `.env` file
6. Click **Save**, then open **Databases > ankivocab > Schemas > public > Tables**.
7. For a diagram, right-click the `ankivocab` database and choose **ERD For Database**.

There are seven tables: our six and `flyway_schema_history`, where Flyway records the migrations. Use pgAdmin to look, not to change tables. Structure changes belong in a new migration.

## Changes from the original plan

| Change | Why |
|---|---|
| `collections` table | Decks can be grouped, for example by book |
| Languages and level on each deck | The app can support more than German |
| `word_type` and `notes` on cards | Articles, plurals and memory tricks |

## Interview questions

**What is the difference between JPA and Hibernate?**
JPA is the specification, Hibernate is an implementation of it. My code mostly uses JPA annotations. Spring Data JPA adds the repositories.

**How do you prevent duplicates when two requests arrive at the same time?**
With a unique constraint in the database. A check in Java alone has a race condition between checking and inserting.

**Explain optimistic and pessimistic locking.**
Optimistic locking checks a version number when saving and fails if somebody else was faster. Pessimistic locking locks the row before the change, so others wait. I use optimistic locking for edits, because two edits of one card are rare.

**What is the N+1 problem?**
One query loads 50 cards, and then each card's deck triggers another query, so there can be 51. Solutions are a `join fetch`, an entity graph or a DTO query. With `LAZY` you decide per query what to load.

**Why `EnumType.STRING`?**
`ORDINAL` stores a position, so reordering the enum corrupts the meaning of old data.

**Why does `cards` have a `user_id`, when the deck already has one?**
Every query filters by user, so this avoids a join. It is deliberate **denormalization**. The risk is that the two could disagree, and the composite foreign key prevents that.

**What does `ON DELETE SET NULL (collection_id)` do?**
When a collection is deleted, only `collection_id` in its decks becomes null. The column list is needed because the foreign key also contains `user_id`, which must keep its value. PostgreSQL supports the list since version 15.

**Why are your unique constraints and foreign keys named?**
The name appears in the error, so the application can turn `uq_cards_user_deck_word` into a clear message.

**When would you use `ON DELETE CASCADE`?**
When the child has no meaning without the parent. The history of a card is deleted with the card. Decks are not deleted with a collection.

## Explain it back

1. Two people save the same card at the same moment. What happens, step by step?
2. Why is it not enough to check for duplicates in Java?
3. What is the difference between an entity and a repository?
