"""Turns text into spoken audio with Google Translate's voice (gTTS). It is free and needs no key."""

import io

from gtts import gTTS
from gtts.tts import gTTSError

from .errors import ServiceError

TIMEOUT = 15


def create_mp3(text: str, language: str) -> bytes:
    try:
        # The dots create a short pause. Without it, players tend to swallow the first sound.
        speech = gTTS(text=f"... {text}", lang=language, timeout=TIMEOUT)
    except ValueError as error:
        raise ServiceError(422, "audio_language_not_supported",
                           f"There is no voice for the language '{language}'", False) from error

    mp3 = io.BytesIO()
    try:
        speech.write_to_fp(mp3)
    except gTTSError as error:
        if getattr(error.rsp, "status_code", None) == 429:
            raise ServiceError(429, "audio_rate_limited", "The voice service's request limit is reached",
                               True) from error
        raise ServiceError(503, "audio_unavailable", "The voice service cannot be reached", True) from error
    if not mp3.getbuffer().nbytes:
        raise ServiceError(503, "audio_unavailable", "The voice service returned no audio", True)
    return mp3.getvalue()
