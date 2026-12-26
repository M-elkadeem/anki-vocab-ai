"""Settings, read from environment variables. The defaults work on a developer's PC."""

import os
from dataclasses import dataclass, field
from pathlib import Path

DEFAULT_MODELS = {
    "claude": "claude-haiku-5-5",
    "gemini": "gemini-flash-latest",
    "openai": "gpt-4o-mini",
}

# The same file that anki_vocab_adder.py uses: one key per line, in the root of the repo.
DEFAULT_KEY_FILE = Path(__file__).resolve().parents[2] / "api_key.txt"


@dataclass(frozen=True)
class Settings:
    provider: str
    model: str
    # repr=False keeps the keys out of logs and error messages.
    api_keys: tuple[str, ...] = field(repr=False)


def load_settings() -> Settings:
    provider = os.environ.get("AI_PROVIDER", "claude").strip().lower()
    if provider not in DEFAULT_MODELS:
        raise RuntimeError(f"AI_PROVIDER must be one of: {', '.join(DEFAULT_MODELS)}")

    keys = os.environ.get(f"{provider.upper()}_API_KEY", "").split(",")
    key_file = Path(os.environ.get("API_KEY_FILE", DEFAULT_KEY_FILE))
    if key_file.is_file():
        keys += key_file.read_text(encoding="utf-8-sig").splitlines()

    # dict.fromkeys removes repeated keys and keeps the order.
    unique_keys = tuple(dict.fromkeys(key.strip() for key in keys if key.strip()))
    return Settings(provider, os.environ.get("AI_MODEL") or DEFAULT_MODELS[provider], unique_keys)
