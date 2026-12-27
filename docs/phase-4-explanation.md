# Phase 4: Login and security

## What exists now

| Method and path | What it does | Needs a token |
|---|---|---|
| `POST /api/auth/register` | create an account | no |
| `POST /api/auth/login` | check the password and return a token | no |
| `GET /api/auth/me` | show who is logged in | yes |
| all other `/api/...` endpoints | as in Phase 3, only with your own data | yes |

Swagger and the health page are open. Everything else is closed, including endpoints that are added later.

The temporary test user is no longer used. Its data is still in the database, but nobody can log in as that user. New accounts start empty.

## Two words to keep apart

- **Authentication**: who are you? Failure gives `401 Unauthorized`.
- **Authorization**: are you allowed to do this? Failure usually gives `403 Forbidden`. For another user's data this API answers `404`, so nobody learns that it exists.

## How passwords are stored

The password itself is never stored, only a **hash**: the result of a one-way function. You can compute the hash from the password, but not the password from the hash. At login, the entered password is hashed and compared.

**BCrypt** is made for this:

- **It is slow on purpose.** A fast hash such as SHA-256 lets an attacker with a stolen database try billions of passwords per second. BCrypt has a cost setting. Each step up doubles the work.
- **It uses a salt**, a random value stored inside the hash. Two users with the same password get different hashes, so precomputed tables are useless.

A BCrypt hash looks like `$2a$10$...`: the version, the cost (10, so 2^10 rounds), then the salt and the hash.

**The 72-byte limit.** BCrypt ignores everything after 72 bytes. Two long passwords with the same beginning would then both work. So registration refuses longer passwords, and login refuses them too. The limit is in bytes, not characters: `ä` needs two bytes in UTF-8, and an emoji four.

## What a JWT is

After the login, the client gets a **JWT** (JSON Web Token) and sends it with each request:

```
Authorization: Bearer eyJhbGciOi...
```

It has three parts, separated by dots:

1. **Header**: the algorithm, here HS256.
2. **Payload**: the content.
3. **Signature**: calculated from the first two parts and a secret key.

Our payload:

```json
{"iss": "anki-vocab-api", "sub": "3", "iat": 1798315200, "exp": 1798318800}
```

`iss` is who issued it, `sub` is the user's id, `iat` is when it was issued, and `exp` is when it expires.

**The payload is not encrypted.** Anyone who has the token can read it, so it contains no email and no password. The signature protects it from **changes**: if someone edits the id, the signature no longer matches, and without the key nobody can make a new one.

The key is `JWT_SECRET` in `.env`: 32 random bytes in Base64. The app does not start with a missing or short key. Whoever has the key can log in as anyone, so it never goes into git. A new key makes all existing tokens invalid.

## The journey of a request

```
Request ─► Security filters ─► Controller ─► Service ─► Database
               │ no valid token
               └─► 401
```

1. Spring Security is a chain of **filters** that run before any controller.
2. `BearerTokenAuthenticationFilter` takes the token from the `Authorization` header.
3. `JwtDecoder` checks the signature, the algorithm, the issuer and the expiry.
4. The result is stored in the `SecurityContext`, which belongs to this one request.
5. The rules in `SecurityConfig` decide whether the request may continue.
6. The service asks `CurrentUser`. `TokenCurrentUser` reads the id from the token and loads the user.

The services from Phase 3 did not change. Only the implementation behind the `CurrentUser` interface was replaced.

## Design decisions

### Spring's own JWT filter

Many tutorials write a JWT filter by hand. This project uses the one from Spring Security (the "OAuth2 resource server" module). It is maintained and tested by security experts, and it handles details such as wrong algorithms. The name mentions OAuth2, but it works for any signed JWT.

### Stateless

The server stores no sessions, so any copy of the server can answer any request.

The price: a token **cannot be taken back** before it expires. That is why it lasted only one hour here. Since the web page exists, it lasts 30 days (see `docs/web-page-explanation.md`). Spring also allows 60 seconds of difference between clocks. The usual next step is a **refresh token**: long-lived, stored in the database and revocable.

### CSRF protection is off

CSRF attacks work because browsers send cookies automatically. This API uses a header that a client must add itself, so the attack does not apply. If the token were in a cookie, CSRF protection would be needed.

### One answer for a wrong email and a wrong password

Both give "Email or password is incorrect". Otherwise an attacker could find out who has an account (**user enumeration**). The response time must not reveal it either: for an unknown email, the password is compared with a dummy hash, so both cases do the same slow work.

Registration does reveal it, because it says that an email is taken. Avoiding that needs email confirmation, which is on the roadmap.

### No transaction in `login`

BCrypt needs some time on purpose. Inside a transaction, the request would hold a database connection during that time, and many logins at once could use up the pool.

### Closed by default

`anyRequest().authenticated()` is the last rule. If a new endpoint is forgotten in the configuration, it is closed, not open.

## Try it in Swagger with two users

1. Start the database and run `BackendApplication`. Open <http://localhost:8081/swagger-ui.html>.
2. Run **GET /api/cards**. The answer is 401.
3. Run **POST /api/auth/register** with an email and a password for user A.
4. Run **POST /api/auth/login** with the same data. Copy the `accessToken` value without the quotes.
5. Click **Authorize** at the top, paste the token, and click **Authorize**, then **Close**.
6. Run **GET /api/auth/me**. You see user A's email.
7. Create a deck and a batch, then list the cards. Note a card id.
8. Register and log in as user B. Click **Authorize**, then **Logout**, and paste B's token.
9. **GET /api/cards** is empty, and **GET /api/cards/{id}** with A's card gives 404.

Use a made-up password, not one you use elsewhere.

In pgAdmin, open the rows of `users`. The `password_hash` column shows only BCrypt hashes.

## The tests

`LoginTest` covers the password limits, the same answer for both login errors, every endpoint without a token, and the two-user scenario. It also tries tokens that are expired, signed with another key, from another issuer, unsigned, or from a deleted account. Together with the earlier phases there are 91 tests.

## Left for later

- Refresh tokens, Google login, password reset, email confirmation and admin roles.
- **Blocking repeated wrong passwords.** Without it, an attacker can keep guessing. This has to be decided before the app goes online in Phase 9.
- HTTPS. Without it, passwords and tokens can be read on the network. The hosting platform provides it in Phase 9.

## Interview questions

**What is the difference between hashing and encryption?**
Encryption can be reversed with a key. Hashing cannot be reversed. Passwords are hashed, because nobody needs to read them again.

**Why BCrypt and not SHA-256?**
SHA-256 is fast, which helps attackers. BCrypt is slow on purpose and has a built-in salt. Argon2 is a newer alternative that also needs a lot of memory.

**What is inside a JWT, and is it secret?**
Header, payload and signature. The payload is only encoded, so anyone can read it. The signature prevents changes.

**How do you log a user out with JWTs?**
The client deletes the token, but the token stays valid until it expires. To really revoke it, you need server-side state, such as a list of blocked tokens or short tokens plus refresh tokens.

**HS256 or RS256?**
HS256 uses one shared secret to sign and to check. RS256 signs with a private key and checks with a public key. RS256 fits when other services must check tokens without being able to create them. Here one application does both, so HS256 is enough.

**What is the "alg none" attack?**
An attacker removes the signature and sets the algorithm to `none`. A careless library accepts it. This decoder only accepts HS256, and a test proves it.

**Why did you disable CSRF?**
The API uses no cookies for authentication, and CSRF needs credentials that the browser sends by itself.

**401 or 403?**
401: I don't know who you are. 403: I know who you are, and you may not do this.

**How do you make sure that users only see their own data?**
Every query contains the user id from the token, never an id sent by the client. Composite foreign keys in the database add a second layer, and a test with two users covers it.

**Where does Spring Security sit in the request?**
In a chain of servlet filters, before the `DispatcherServlet`. That is why its errors do not reach a `@RestControllerAdvice` by themselves. Here the entry point passes them on, so they have the same JSON format.

## Explain it back

1. What happens between entering a password and getting a token?
2. Someone changes the user id inside their token. Why does that not work?
3. Why does user B get a 404 for user A's card, and not a 403?
