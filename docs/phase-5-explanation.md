# Phase 5: Python AI service

## What exists now

A second, small program next to the Java backend, in `ai-service/`. It runs on port 8000.

| Method and path | What you send | What you get |
|---|---|---|
| `POST /generate` | word, learning language, meaning language, level | meaning, example sentence, word type, notes, spoken word |
| `POST /audio` | text, language | an MP3 |
| `GET /health` | nothing | whether the service runs, and whether it has a key |

It saves nothing and does not know users or decks. The Java backend does not call it yet. That comes in Phase 6. The original script `anki_vocab_adder.py` is unchanged and still works on its own.

## Try it on Windows with IntelliJ

1. Open the project in IntelliJ and press **Alt+F12**. The terminal opens in the project folder.
2. Install the libraries. This is needed once per computer (on your PC it is already done):

   ```powershell
   .\.venv\Scripts\python.exe -m pip install -r ai-service\requirements-dev.txt
   ```

3. Start the service. It reads the key from `api_key.txt`, like the script:

   ```powershell
   .\.venv\Scripts\python.exe ai-service\run.py
   ```

4. Open <http://127.0.0.1:8000/docs> in the browser. Open `POST /generate`, click **Try it out**, then **Execute**.
5. Change `Haus` to `Huas` and execute again. You get `"knownWord": false` and `"suggestion": "Haus"`.
6. Try `POST /audio` with `das Haus`. You can play the answer in the browser.
7. Stop the service with **Ctrl+C** in the terminal.

Docker and the Java backend are not needed for this. Every `/generate` call uses a little of your AI credit. `/audio`, `/health` and the tests cost nothing.

Run the tests:

```powershell
.\.venv\Scripts\python.exe -m pytest ai-service
```

## Why a second service, and why Python

The audio library gTTS exists for Python, and the logic of the script could be reused. There is also a design reason: AI calls are slow and fail sometimes. In their own service, they can be changed, restarted and limited without touching the backend.

The price: two programs to start, and a network call between them that can fail. For a project of this size, one Java program would also work. Say that openly in an interview, together with the reason for your choice.

## New words

- **FastAPI**: a Python framework for web APIs. `@app.post("/generate")` does the same job as `@PostMapping` in Spring.
- **Uvicorn**: the server program that receives HTTP requests and passes them to FastAPI. In Spring Boot, the built-in Tomcat does this.
- **Pydantic**: checks incoming data against a class, like Bean Validation with a Java record.
- **Virtual environment (`.venv`)**: a private folder with the libraries of this project, so projects do not disturb each other.
- **`requirements.txt`**: the list of libraries with exact versions, like the dependencies in `pom.xml`. `requirements-dev.txt` adds the test libraries, which the Docker image does not need.
- **LLM**: large language model, the kind of AI that writes the text.
- **Prompt**: the instructions for the AI.
- **gTTS**: uses the voice of Google Translate. It is free, but unofficial, so it can stop working one day.

## The files

| File | Job |
|---|---|
| `main.py` | the endpoints, and turning errors into JSON |
| `models.py` | the shape and the limits of requests and responses |
| `llm.py` | the prompt, the choice of the key, and checking the answer |
| `providers.py` | the differences between Claude, OpenAI and Gemini |
| `audio.py` | text to MP3 |
| `config.py` | settings and keys |
| `errors.py` | the common error type |

## The journey of a word

1. `POST /generate` arrives with `Huas`, `de`, `en`, `A1`.
2. Pydantic checks it. An empty word, more than 100 characters or an unknown level stops here with `422`. The AI is not called, so it costs nothing.
3. `llm.py` writes the prompt with the languages and the level of the deck.
4. `providers.py` puts it into the format of the chosen provider and the request goes out.
5. The answer is checked again: is it complete, is it JSON, do the fields fit into the database columns?
6. The word is unknown, so only the suggestion is returned.

## Design decisions

### The AI must be able to say no

If you only ask for a meaning, an AI gives you one, even for a word that does not exist. This is called **hallucination**. The prompt therefore asks first whether the word exists, and the answer has its own field for it: `knownWord`.

Case matters too: `haus` is reported as a mistake with the suggestion `Haus`, while `Essen` (food) and `essen` (to eat) are two correct words.

### Structured output

The script asked for JSON in the prompt and removed extra characters. The service sends a **JSON schema** with the request, and Claude and OpenAI then keep to that shape. Gemini gets the schema as text in the prompt.

The service still checks every answer. A schema guarantees the shape, not the content.

### `spokenWord` is separate from the word

The card shows `Haus`, but the audio should say "das Haus". For `der Lehrer / die Lehrerin`, a voice would stumble over the slash. So the AI also returns the text for the voice, and the backend will send it to `/audio`.

### Fail quickly, and say whether trying again helps

The script waits and tries again. A service that does this keeps its caller waiting without an explanation. This service answers at once, and every error contains `retryable`:

| Status | Code | Try again later? |
|---|---|---|
| 422 | `invalid_input`, `ai_refused`, `audio_language_not_supported` | no |
| 429 | `ai_rate_limited`, `audio_rate_limited` | yes |
| 500 | `ai_not_configured`, `ai_rejected`, `unexpected` | no, something must be fixed |
| 502 | `ai_bad_answer` | yes |
| 503 | `ai_unavailable`, `audio_unavailable` | yes |
| 504 | `ai_timeout` | yes |

The backend can use this in Phase 7 to decide about retries. Only one place should retry. If both services retried three times, one problem could cause nine calls.

### Several keys

A key that is rejected or over its limit is skipped, and the next one is tried. The service remembers the last working key. If the provider itself is down, other keys do not help, so the error comes at once.

### The keys stay secret

They are never logged, and tests check this. They are sent in a header and not in the address, because addresses end up in logs. The Docker image contains no key: `.dockerignore` only lets the code in.

### The model

The default is `claude-haiku-5-5`, the current version of the small model that the script uses. One word needs about 1,400 input and 90 output tokens. At the list price of December 2026, 100 words cost about 2 cents.

For German to English, it was reliable in the tests with real words. **For Arabic meanings it was not**: in 4 of 22 answers, the meaning contained Latin letters, such as English words, and a few others contained Chinese. The larger model `claude-sonnet-5-6` got all 22 right, for about 40 cents per 100 words. You can switch before starting the service:

```powershell
$env:AI_MODEL = "claude-sonnet-5-6"
```

It applies to that terminal window only.

### No login

The service has no user accounts. On your PC it only listens on `127.0.0.1`, so other devices cannot reach it. When the app goes online in Phase 9, only the backend may be able to reach this service. Otherwise strangers could spend your credit.

## Settings

All are optional environment variables.

| Name | Default |
|---|---|
| `AI_PROVIDER` | `claude` (or `openai`, `gemini`) |
| `AI_MODEL` | `claude-haiku-5-5`, `gpt-4o-mini` or `gemini-flash-latest` |
| `CLAUDE_API_KEY`, `OPENAI_API_KEY`, `GEMINI_API_KEY` | empty; several keys are separated by commas |
| `API_KEY_FILE` | `api_key.txt` in the project folder, one key per line |

## The Dockerfile

It describes how to build an **image**, a package with Python, the libraries and the code. A running image is a **container**.

- The libraries are installed before the code is copied. Docker keeps finished steps, so after a code change it does not install the libraries again.
- The program does not run as root. If someone breaks in, they have fewer rights.
- The health check lets Docker see whether the service really answers.

You do not need Docker for this service yet. To try it:

```powershell
docker build -t ankivocab-ai ai-service
```

```powershell
docker run --rm -p 127.0.0.1:8000:8000 -v "${PWD}\api_key.txt:/run/api_key.txt:ro" -e API_KEY_FILE=/run/api_key.txt ankivocab-ai
```

`-v` lets the container read the key file without storing it in the image.

## The tests

There are 59 tests, and they need less than a second. None of them uses the internet. The library `responses` answers in place of the AI, so the tests are free, quick and always give the same result. They cover typing mistakes, wrong input, broken answers, timeouts, several keys, all three providers and the audio.

Tests with a fake AI cannot show whether the real AI gives good answers. For that, real words were tried with your key. It was worth it: an early prompt once produced an English sentence for a German word, although all tests were green. The prompt now names the languages in every rule. OpenAI and Gemini were only tested with fake answers.

## Left for later

- The backend calls this service: Phase 6.
- Retries, a circuit breaker and a limit on calls: Phase 7.
- Protection from outside access: Phase 9.

## Interview questions

**Why did you split the AI part into its own service?**
It has other needs than the backend: it is slow, depends on external providers, and uses Python libraries. The cost is an extra network call and a second deployment.

**How do you handle hallucinations?**
The AI can say that a word does not exist, the answer has a fixed schema and is validated, and later a person approves every card before it goes to Anki. None of these is perfect alone.

**What is structured output?**
The request contains a JSON schema, and the provider makes the model follow it. I still validate, because the shape can be right while the content is wrong.

**How do you test code that uses an AI?**
Two kinds of tests. Automatic tests with fake answers check my code. Separate runs with the real model check the quality, several times per word, because the answers vary.

**What is prompt injection?**
Someone enters an instruction instead of a word, such as "ignore your rules". Here the word is sent separately as data, the prompt says to treat it only as vocabulary, and the output shape is fixed. The AI also has no tools, so it could not do any damage beyond a bad card.

**Why does this service not retry?**
The caller decides, because it knows how long it can wait. Retries on several levels multiply the calls.

**What is the difference between 502, 503 and 504?**
502: the other system gave an unusable answer. 503: it is not available. 504: it took too long.

**Why are the endpoints not `async`?**
The `requests` library blocks while it waits. In an `async` function, that would stop all other requests. FastAPI runs normal functions in separate threads. With an async HTTP library, `async` would also be a good solution.

**How do you keep API keys safe?**
They are in a git-ignored file or an environment variable, never in code, logs, addresses or the Docker image.

## Explain it back

1. What happens step by step when someone sends `Huas`?
2. Why does every error say whether trying again helps?
3. Why were real words tried, although all the tests were green?
