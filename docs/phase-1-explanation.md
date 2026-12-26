# Phase 1: Project setup

## What exists now

- `backend/`: a Spring Boot application (Java 21, Maven) that starts, connects to PostgreSQL and reports its health.
- `docker-compose.yml`: PostgreSQL 16 in a container, with a named volume and a healthcheck.
- `.env.example`: the list of settings the project needs. The real values live in `.env`, which git ignores.
- Flyway, with a first (baseline) migration.
- Three automated tests that run against a real, throwaway PostgreSQL.

There are no tables, endpoints or logins yet. Those are Phases 2, 3 and 4.

## How to run it

From the repo root, with Docker Desktop running:

```powershell
docker compose up -d db
```

```powershell
cd backend
```

```powershell
.\mvnw.cmd spring-boot:run
```

Open <http://localhost:8081/actuator/health>. Run the tests with `.\mvnw.cmd test`.

## What happens when the app starts

1. `BackendApplication.main` calls `SpringApplication.run`.
2. Spring reads `application.yml`, then `.env`, then `application-dev.yml` (the dev profile is active).
3. Spring creates the **application context**: a container holding all the objects ("beans") the app needs, connected to each other.
4. It opens a **connection pool** (HikariCP) to PostgreSQL.
5. **Flyway** compares the migration files with the `flyway_schema_history` table and runs the ones that are missing.
6. **Hibernate** starts and checks that the entity classes match the tables.
7. The embedded **Tomcat** web server starts listening for requests.

If the database is down, the app fails at startup. That is better than starting and failing on the first user request.

## The concepts

### Spring and Spring Boot

**Spring** is a framework built around **dependency injection**: a class states what it needs in its constructor, and Spring supplies it. The class does not create its own collaborators, so a test can hand it a fake one.

**Spring Boot** adds three things on top:

- **Starters**: one dependency brings a tested set of libraries. `spring-boot-starter-webmvc` brings Spring MVC, JSON support and Tomcat.
- **Auto-configuration**: Boot looks at the classpath and the settings and creates sensible beans. It sees the PostgreSQL driver and a database URL, so it creates a `DataSource`.
- **An embedded server**: the app is a normal Java program, with no separate Tomcat to install.

`@SpringBootApplication` combines three annotations: `@SpringBootConfiguration`, `@EnableAutoConfiguration` and `@ComponentScan`. The scan covers the package of that class and everything below it, which is why the class sits in the top package, `com.ankivocab`.

### Maven and the wrapper

`pom.xml` describes the dependencies and the build. The parent, `spring-boot-starter-parent`, manages the versions, so most dependencies have no version number of their own. `mvnw` downloads the right Maven version, so nobody has to install Maven.

### Docker Compose

- An **image** is a template (`postgres:16-alpine`). A **container** is a running copy of it.
- The **volume** `db-data` stores the data outside the container. `docker compose down` keeps it. `docker compose down -v` deletes it.
- The **healthcheck** runs `pg_isready`. A started container is not always a ready database, and other services will wait for "healthy" later.
- The port is bound to `127.0.0.1`, so other devices on the network cannot reach the database.
- `127.0.0.1:5433:5432` means port 5433 on the laptop leads to port 5432 in the container. This laptop already uses 5432 for another PostgreSQL and 8080 for another project, so this project uses 5433 and 8081.

### Configuration and secrets

The same code must run on a laptop and in the cloud, so everything that differs comes from **environment variables**. `${DB_PORT:5433}` means "use `DB_PORT`, or 5433 if it is not set". The database name, user and password have no default, so a missing value causes a failure instead of a silent guess.

Locally, Spring imports `.env`. Real environment variables take precedence over that file, so the cloud deployment needs no code change.

### Profiles

A profile is a named set of extra settings. `spring-boot:run` activates `dev`, which shows health details and SQL logs. The packaged jar does not activate it, so a deployment starts with the safer settings unless somebody changes that on purpose.

### Flyway

Flyway is version control for the database. Each change is a file: `V1__baseline.sql`, `V2__...sql`. Flyway records each applied file and its **checksum**. If somebody edits a file that already ran, startup fails, because databases would otherwise drift apart without anyone noticing. The rule is: never edit an applied migration, add a new one.

`V1` only runs `SELECT 1`. It proves the wiring works and starts the history.

### `ddl-auto: validate`

Hibernate can create tables from the Java classes. That is handy for a demo but risky with real data, because nobody reviews the SQL. Here Flyway owns the schema and Hibernate only validates it.

### `open-in-view: false`

By default, Spring Boot keeps the database session open until the web response is finished. That hides extra queries during JSON conversion and holds connections for longer. With it off, all data must be loaded inside the service layer.

### Actuator

Actuator adds operational endpoints. Only `health` is exposed. Others, such as `env`, could reveal configuration. The health check includes the database, so it reports `DOWN` when PostgreSQL is unreachable, and a hosting platform can react to that.

### Logging

The app logs through SLF4J (the interface) and Logback (the implementation). The level is `INFO` by default. In dev, our own code and Hibernate's SQL log at `DEBUG`.

### Testcontainers

The tests start a temporary PostgreSQL 16 in Docker and remove it afterwards. `@ServiceConnection` points Spring at that container. The alternative, the in-memory database H2, is quicker but behaves differently from PostgreSQL. This matters later, for example for `FOR UPDATE SKIP LOCKED`.

## Decisions that differ from the plan

| Plan | What was built | Why |
|---|---|---|
| Spring Boot 3.x | Spring Boot 4.1 | Free support for 3.5, the last 3.x line, ended on 30 June 2026, and the official generator only offers 4.x. The concepts are the same. |
| Testcontainers in Phase 8 | Added now | Phase 2 already needs a repository test against a real database. |

## Interview questions

**What does Spring Boot add to Spring?**
Starters, auto-configuration and an embedded server. I can override any default by defining my own bean or setting.

**What is dependency injection, and why use it?**
A class receives its dependencies from outside. This keeps classes loosely coupled and easy to test. I prefer constructor injection, because the dependencies are visible and the fields can be `final`.

**Why Flyway instead of `ddl-auto: update`?**
Migrations are reviewed, ordered and repeatable, and every environment runs the same SQL. `update` makes its own decisions and cannot handle cases such as renaming a column or moving data.

**What happens if you edit a migration that has already run?**
The checksum no longer matches and Flyway stops the startup. The fix is a new migration.

**How do you handle secrets?**
They come from environment variables. `.env` is ignored by git, and `.env.example` documents the names without real values.

**Why test against real PostgreSQL and not H2?**
H2 has a different SQL dialect and different locking. A test can pass on H2 and the same code can fail in production. The cost is slower tests and a need for Docker.

**What is a connection pool?**
Opening a database connection is slow, so a pool keeps some open and lends them out. If all are busy, a request waits and eventually times out, so slow transactions can block the whole app.

**Why did you turn off `open-in-view`?**
It hides N+1 queries and holds connections during response rendering. With it off, I have to decide what to load in the service layer.

**How does the app know the database is healthy?**
Actuator's database health indicator checks a connection from the pool, and the result is part of `/actuator/health`.

## Explain it back

Try answering these in your own words:

1. What happens between running `mvnw spring-boot:run` and the health page showing `UP`?
2. Who creates the tables, Flyway or Hibernate? What does the other one do?
3. Where does the database password come from on the laptop, and where will it come from in the cloud?
