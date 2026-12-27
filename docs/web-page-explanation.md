# The web page

## What exists now

You no longer need Swagger for your daily work. Open <http://localhost:8081>, and do everything with buttons:

- log in once, and stay logged in for 30 days
- choose one of your decks from Anki, or make a new one
- type words, and see which ones Anki already has
- watch the cards appear, and listen to them
- edit a card, or tell the AI what to change, and undo it
- approve one card or all complete ones, and send them to Anki

Nothing needs to be installed for it. HTML, CSS and JavaScript are not programs. They are three kinds of text files, and every browser understands them. Swagger and the old window still work as before.

| | Before | Now |
|---|---|---|
| Backend tests | 359 | 369 |
| Planted mistakes that the tests notice (PIT) | 299 of 303 | 310 of 314 |

The number of planted mistakes is higher because there is more code. The JavaScript has no automatic tests. I tried it in a real browser, with a stand-in for the AI and Anki.

## Try it on Windows with IntelliJ

This uses the AI for about three words.

**Start**

1. Open Docker Desktop and Anki. In the IntelliJ terminal (**Alt+F12**):

   ```powershell
   docker compose up -d
   ```

2. Start the AI service in the same terminal, and leave it running:

   ```powershell
   .\.venv\Scripts\python.exe ai-service\run.py
   ```

3. Stop `BackendApplication` if it runs, then start it again.
4. Open <http://localhost:8081> and log in with the account that you use in Swagger.

**Make cards**

5. Choose **Test** under "Deck in Anki". If a small window asks for your level, choose it and click **Use this deck**. This way, your real decks stay as they are.
6. Type these words, one per line. The third one is wrong on purpose:

   ```
   Gabel
   Kissen
   Schrnk
   ```

7. Click **Make cards**. The finished cards appear by themselves after some seconds. If Anki or this deck already has a word, you see that on the left.

**Check them**

8. Click the round button next to a word to listen.
9. On "Schrnk", click **Use “Schrank”**. (The AI writes the suggestion, so it can look a little different.)
10. On "Gabel", click **Change with AI** and then **Easier sentence**. After that, click **Undo change**.
11. On "Kissen", click **Edit**, change the meaning, and click **Save**.

**Send them**

12. Click **Approve 3 complete cards**. Then open **Ready for Anki** and click **Send 3 cards to Anki**.
13. Look into the deck "Test" in Anki.

If something is wrong, a small message at the bottom of the page says what to do.

## New words

- **HTML**: the content of a page, such as headings, fields and buttons.
- **CSS**: how it looks, such as colors, sizes and positions.
- **JavaScript**: what happens when you click.
- **Frontend**: the part in the browser. The Java program is the **backend**.
- **fetch**: the JavaScript command for calling the API. It does the same as **Execute** in Swagger.
- **State**: everything the page knows at this moment, such as the open tab and the list of cards.
- **localStorage**: a small memory in the browser for this one page. It still exists after you close the window.
- **Polling**: asking again and again whether something is new.
- **XSS** (cross-site scripting): an attack where a text turns into a program in somebody's browser.
- **Content-Security-Policy**: a list of rules that the server sends with the page. The browser follows them, for example "only run programs from this server".

## What happens when you click "Make cards"

1. `app.js` reads the text field and makes a list of words.
2. It calls `POST /api/batches`, just as you did in Swagger. Your token goes into the header.
3. The backend answers right away. The page shows how many cards are being made.
4. The background workers of Phase 5 ask the AI.
5. The page asks every two seconds: "Are there news?" When a card is ready, it draws the list again.
6. When no card is being made any more, it only asks every ten seconds.

So the page has no rules of its own. All rules stay in the backend, where the tests are. The page is only a more comfortable way to call it.

## The files

All of them are in `backend/src/main/resources/static`. Spring Boot serves everything in this folder.

| File | What is in it |
|---|---|
| `index.html` | the frame of the page: login, word field, empty places for the cards |
| `style.css` | the look. The colors are at the top, so you can change them there |
| `app.js` | reads the cards, draws them, and reacts to clicks |
| `icon.svg` | the small picture in the browser tab |

### The idea of app.js

Most of the 800 lines follow one pattern:

```
click  →  call the backend  →  change the state  →  draw() again
```

`draw()` never asks "what has changed?". It builds the list from the state each time. This is the basic idea of React and similar libraries too.

## What changed in the backend

| Change | Why |
|---|---|
| The page files open without a login | You cannot log in on a page that you cannot open. The files contain no data |
| The login lasts 30 days, before it was one hour | Nobody wants to type a password every hour |
| Links to a sound still last one hour | They used the same setting before. Now they have their own |
| `POST /api/decks/{id}/approve-all` and `retry-all` | The page shows the whole deck, not one batch |
| `GET /api/cards?status=NEW,FAILED` takes several statuses | The tab "To check" contains five of them |
| `canUndo` on each card | The page only shows "Undo change" if it works |
| A card without any text can be made again | If you rejected a failed card and took it back, nothing could repair it before |
| The rules of the Content-Security-Policy | Protection against XSS |

## Design decisions

### Plain files and no React

React needs Node.js, hundreds of packages and an extra build step. This page has one screen, so plain JavaScript is enough. The price: with many more screens, one long `app.js` would become hard to read.

### The page and the API have the same address

Both are on `localhost:8081`. So no CORS rules are needed, and one start button starts both.

### Where the token is stored

It is in localStorage. That is simple and works with the API as it is. The danger: a foreign script on the page could read it. Three things protect against that:

1. Each text from a card goes through `esc()`, which makes `<` harmless.
2. The Content-Security-Policy forbids foreign scripts.
3. The page loads nothing from other websites.

The usual alternative is a cookie that JavaScript cannot read. It then needs protection against CSRF.

### 30 days

A token cannot be taken back (see Phase 4). **Log out** only deletes it in your browser. For a program on your own PC, this is fine. On the internet, a short token together with a refresh token would be better.

### Approve only what was on the screen

"Approve 3 complete cards" sends the three card numbers. If a fourth card gets ready in the same second, it is not approved, because you have not seen it.

### Polling and no WebSocket

With a WebSocket, the backend could tell the page about news itself. That saves requests, but it needs more code on both sides. For one user on one PC, a small question every two seconds costs almost nothing.

### The font

The design had a font from Google. The real page uses the font of Windows, so it loads nothing from the internet. The letters look slightly different.

## Left for later

- Phase 9: one command that starts the database, the backend and the AI service.
- Phase 9: only this PC should be able to reach the backend and the AI service, and many wrong passwords should be blocked.
- Automatic tests for the page in a real browser.

## Interview questions

**How does your frontend talk to the backend?**
With `fetch` and JSON. The token is in the `Authorization` header. The page uses the same API as every other client.

**How do you prevent XSS?**
Every text is escaped before it becomes HTML, and a Content-Security-Policy forbids scripts from other places and inside the HTML. So there are two independent protections.

**Why not React?**
One screen, one user, and no build step. I would choose React or Vue for many screens with shared parts, or for a team.

**What happens if the same card is open in two windows?**
Each edit sends the version of the card. If it is old, the backend answers `409`. The page keeps the typed text and says that the card was changed.

**What is CORS, and why don't you need it?**
A browser does not let a page read answers from another address unless that address allows it. Here, the page and the API have the same address.

## Explain it back

1. Which of the three languages would you change to get another color? Which one for a new button that does something?
2. Why may everybody open `index.html`, but not `/api/cards`?
3. A card has the meaning `<b>house</b>`. What do you see on the page, and why?
4. Why does the page send the card numbers when you approve all cards?
5. What does **Log out** do, and what does it not do?
