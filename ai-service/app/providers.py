"""How to talk to each AI provider: build the request, read the answer. No error handling here."""

import json
from typing import Any

from .config import Settings


class UnusableAnswer(Exception):
    """The provider answered, but without a usable text."""


class Refused(Exception):
    """The AI declined to answer."""


def build_request(settings: Settings, key: str, system: str, question: str,
                  schema: dict[str, Any]) -> tuple[str, dict[str, str], dict[str, Any]]:
    """Returns (url, headers, json_body). The key always goes in a header, because URLs end up in logs."""
    if settings.provider == "claude":
        return (
            "https://api.anthropic.com/v1/messages",
            {"x-api-key": key, "anthropic-version": "2026-10-21"},
            {
                "model": settings.model,
                # Room for the model's thinking plus the short answer.
                "max_tokens": 4000,
                "system": system,
                "messages": [{"role": "user", "content": question}],
                "output_config": {"effort": "low", "format": {"type": "json_schema", "schema": schema}},
            },
        )
    if settings.provider == "openai":
        return (
            "https://api.openai.com/v1/chat/completions",
            {"Authorization": f"Bearer {key}"},
            {
                "model": settings.model,
                "messages": [{"role": "system", "content": system}, {"role": "user", "content": question}],
                "response_format": {
                    "type": "json_schema",
                    "json_schema": {"name": "flashcard", "strict": True, "schema": schema},
                },
            },
        )
    return (
        f"https://generativelanguage.googleapis.com/v1beta/models/{settings.model}:generateContent",
        {"x-goog-api-key": key},
        {
            "systemInstruction": {"parts": [{"text": f"{system}\nAnswer with JSON for this schema: {json.dumps(schema)}"}]},
            "contents": [{"role": "user", "parts": [{"text": question}]}],
            "generationConfig": {"responseMimeType": "application/json"},
        },
    )


def read_answer(provider: str, data: dict[str, Any]) -> str:
    """Finds the text in the provider's response."""
    try:
        if provider == "claude":
            if data["stop_reason"] == "refusal":
                raise Refused
            if data["stop_reason"] != "end_turn":
                raise UnusableAnswer(f"stop_reason {data['stop_reason']}")
            # The answer can start with thinking blocks, so look for the text by type.
            return [block["text"] for block in data["content"] if block["type"] == "text"][-1]
        if provider == "openai":
            message = data["choices"][0]["message"]
            if message.get("refusal"):
                raise Refused
            return message["content"]
        return data["candidates"][0]["content"]["parts"][0]["text"]
    except (KeyError, IndexError, TypeError) as error:
        raise UnusableAnswer("unexpected response format") from error
