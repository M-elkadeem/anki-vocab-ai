"""Shared test setup. No test talks to a real AI: `responses` replaces the network."""

import json

import pytest
import responses
from fastapi.testclient import TestClient

from app.config import Settings
from app.llm import LlmClient
from app.main import app, get_llm, get_settings

CLAUDE_URL = "https://api.anthropic.com/v1/messages"

HAUS = {
    "known_word": True,
    "suggestion": None,
    "meaning": "house",
    "example_sentence": "Das Haus ist groß.",
    "word_type": "noun",
    "notes": "das Haus, die Häuser",
    "spoken_word": "das Haus",
}


def claude_body(answer, stop_reason="end_turn"):
    text = answer if isinstance(answer, str) else json.dumps(answer)
    return {
        "stop_reason": stop_reason,
        "content": [{"type": "thinking", "thinking": "", "signature": "x"}, {"type": "text", "text": text}],
    }


@pytest.fixture
def network():
    """Every request that a test did not announce fails, so nothing can reach the internet."""
    with responses.RequestsMock(assert_all_requests_are_fired=False) as mock:
        yield mock


@pytest.fixture
def make_client(network):
    def make(provider="claude", keys=("key-1",), model="test-model"):
        settings = Settings(provider, model, tuple(keys))
        llm = LlmClient(settings)
        app.dependency_overrides[get_settings] = lambda: settings
        app.dependency_overrides[get_llm] = lambda: llm
        return TestClient(app, raise_server_exceptions=False)

    yield make
    app.dependency_overrides.clear()


@pytest.fixture
def client(make_client):
    return make_client()
