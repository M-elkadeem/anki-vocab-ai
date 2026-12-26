"""The HTTP endpoints. FastAPI also creates a test page at /docs."""

import logging
from functools import lru_cache
from typing import Annotated, Any

from fastapi import Depends, FastAPI, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from .audio import create_mp3
from .config import Settings, load_settings
from .errors import ServiceError
from .llm import LlmClient
from .models import AudioRequest, GenerateRequest, GenerateResponse, HealthResponse, ReviseRequest, ReviseResponse

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
log = logging.getLogger("ai-service")

app = FastAPI(title="Anki Vocab AI service", description="Creates the content and the audio of flashcards.")


@lru_cache
def get_settings() -> Settings:
    return load_settings()


@lru_cache
def get_llm() -> LlmClient:
    return LlmClient(get_settings())


# These are plain functions, not async: FastAPI runs them in worker threads, so a slow AI call
# does not block other requests.
@app.post("/generate", summary="Create the content of a flashcard")
def generate(request: GenerateRequest, llm: Annotated[LlmClient, Depends(get_llm)]) -> GenerateResponse:
    result = llm.generate(request)
    log.info("Generated: %s to %s, %s, known word: %s", request.learning_language, request.meaning_language,
             request.level, result.known_word)
    return result


@app.post("/revise", summary="Change the content of a flashcard")
def revise(request: ReviseRequest, llm: Annotated[LlmClient, Depends(get_llm)]) -> ReviseResponse:
    result = llm.revise(request)
    log.info("Revised, fits card: %s", result.fits_card)
    return result


@app.post("/audio", summary="Create an MP3 of a word or sentence", response_class=Response,
          responses={200: {"content": {"audio/mpeg": {"schema": {"type": "string", "format": "binary"}}}}})
def audio(request: AudioRequest) -> Response:
    return Response(create_mp3(request.text, request.language), media_type="audio/mpeg")


@app.get("/health", summary="Is the service running?")
def health(settings: Annotated[Settings, Depends(get_settings)]) -> HealthResponse:
    """Does not call the AI, so it costs nothing."""
    return HealthResponse(status="UP", provider=settings.provider, model=settings.model,
                          key_configured=bool(settings.api_keys))


def _problem(status: int, code: str, detail: str, retryable: bool, headers: dict[str, str] | None = None,
             **extra: Any) -> JSONResponse:
    """The same format as the errors of the Java backend (ProblemDetail), plus `code` and `retryable`."""
    return JSONResponse({"status": status, "detail": detail, "code": code, "retryable": retryable, **extra},
                        status_code=status, headers=headers, media_type="application/problem+json")


@app.exception_handler(ServiceError)
def on_service_error(_: Request, error: ServiceError) -> JSONResponse:
    headers = {"Retry-After": error.retry_after} if error.retry_after else None
    return _problem(error.status, error.code, error.detail, error.retryable, headers)


@app.exception_handler(RequestValidationError)
def on_invalid_input(_: Request, error: RequestValidationError) -> JSONResponse:
    problems = [{"field": ".".join(str(part) for part in problem["loc"][1:]), "message": problem["msg"]}
                for problem in error.errors()]
    return _problem(422, "invalid_input", "Some fields are not valid", False, errors=problems)


@app.exception_handler(Exception)
def on_unexpected_error(_: Request, error: Exception) -> JSONResponse:
    # Starlette writes the details to the log.
    return _problem(500, "unexpected", "Something went wrong", False)
