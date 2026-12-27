import json
import logging

import pytest
import requests

from .conftest import CLAUDE_URL, HAUS, claude_body

REQUEST = {"word": "Haus", "learningLanguage": "de", "meaningLanguage": "en", "level": "A1"}


def generate(client, **changes):
    return client.post("/generate", json=REQUEST | changes)


def assert_problem(response, status, code, retryable):
    assert response.status_code == status
    assert response.headers["content-type"] == "application/problem+json"
    body = response.json()
    assert (body["code"], body["retryable"]) == (code, retryable)


# ---------- the normal case ----------

def test_returns_the_content_of_the_card(client, network):
    network.post(CLAUDE_URL, json=claude_body(HAUS))

    response = generate(client)

    assert response.status_code == 200
    assert response.json() == {
        "knownWord": True,
        "suggestion": None,
        "meaning": "house",
        "exampleSentence": "Das Haus ist groß.",
        "wordType": "noun",
        "notes": "das Haus, die Häuser",
        "spokenWord": "das Haus",
    }


def test_sends_the_settings_of_the_deck_to_the_ai(client, network):
    network.post(CLAUDE_URL, json=claude_body(HAUS))

    generate(client, word="  la   casa ", learningLanguage="es", meaningLanguage="ar", level="B2")

    sent = network.calls[0].request
    body = json.loads(sent.body)
    assert sent.headers["x-api-key"] == "key-1"
    assert body["model"] == "test-model"
    assert json.loads(body["messages"][0]["content"]) == {"word": "la casa"}
    assert "learns Spanish (es) at CEFR level B2 and wants explanations in Arabic (ar)" in body["system"]


def test_language_without_a_known_name_is_sent_as_its_code(client, network):
    network.post(CLAUDE_URL, json=claude_body(HAUS))
    generate(client, learningLanguage="xx")
    body = json.loads(network.calls[0].request.body)
    assert "learns xx at" in body["system"]


def test_spoken_word_falls_back_to_the_word(client, network):
    network.post(CLAUDE_URL, json=claude_body(HAUS | {"spoken_word": None}))
    assert generate(client).json()["spokenWord"] == "Haus"


# ---------- typing mistakes ----------

def test_typing_mistake_returns_a_suggestion_and_no_invented_content(client, network):
    network.post(CLAUDE_URL, json=claude_body(HAUS | {"known_word": False, "suggestion": "Haus"}))

    body = generate(client, word="Huas").json()

    assert body["knownWord"] is False
    assert body["suggestion"] == "Haus"
    assert body["meaning"] is body["exampleSentence"] is body["notes"] is body["spokenWord"] is None


def test_unknown_word_without_a_suggestion(client, network):
    network.post(CLAUDE_URL, json=claude_body(HAUS | {"known_word": False, "suggestion": None}))
    assert generate(client, word="xqzt").json() == {
        "knownWord": False, "suggestion": None, "meaning": None, "exampleSentence": None,
        "wordType": None, "notes": None, "spokenWord": None}


# ---------- invalid input never reaches the AI ----------

@pytest.mark.parametrize(("field", "value"), [
    ("word", ""), ("word", "   "), ("word", "?!"), ("word", "a\u0000b"), ("word", "x" * 101), ("word", None),
    ("learningLanguage", "German"), ("meaningLanguage", ""), ("level", "Z9"),
])
def test_invalid_input_costs_nothing(client, network, field, value):
    response = generate(client, **{field: value})

    assert_problem(response, 422, "invalid_input", False)
    assert [problem["field"] for problem in response.json()["errors"]] == [field]
    assert len(network.calls) == 0


# ---------- unusable answers ----------

@pytest.mark.parametrize("answer", [
    "not json",
    HAUS | {"meaning": None},
    HAUS | {"example_sentence": "  "},
    HAUS | {"meaning": "x" * 501},
    HAUS | {"word_type": "banana"},
    {"meaning": "house"},
])
def test_unusable_answer_is_a_retryable_error(client, network, answer):
    network.post(CLAUDE_URL, json=claude_body(answer))
    assert_problem(generate(client), 502, "ai_bad_answer", True)


@pytest.mark.parametrize("stop_reason", ["max_tokens", "schema_enforcement_failed"])
def test_incomplete_answer_is_not_used(client, network, stop_reason):
    network.post(CLAUDE_URL, json=claude_body(HAUS, stop_reason))
    assert_problem(generate(client), 502, "ai_bad_answer", True)


def test_response_without_json_is_unusable(client, network):
    network.post(CLAUDE_URL, body="<html>")
    assert_problem(generate(client), 502, "ai_bad_answer", True)


def test_refusal_is_not_retryable(client, network):
    network.post(CLAUDE_URL, json={"stop_reason": "refusal", "content": []})
    assert_problem(generate(client), 422, "ai_refused", False)


# ---------- provider errors ----------

@pytest.mark.parametrize("status", [500, 503, 529])
def test_provider_problem_is_reported_at_once(client, network, status):
    network.post(CLAUDE_URL, status=status, json={"error": {"type": "overloaded_error"}})

    assert_problem(generate(client), 503, "ai_unavailable", True)
    assert len(network.calls) == 1


@pytest.mark.parametrize(("error", "status", "code"), [
    (requests.ReadTimeout(), 504, "ai_timeout"),
    (requests.ConnectTimeout(), 503, "ai_unavailable"),
    (requests.ConnectionError(), 503, "ai_unavailable"),
])
def test_network_problems(client, network, error, status, code):
    network.post(CLAUDE_URL, body=error)
    assert_problem(generate(client), status, code, True)


def test_missing_key(make_client, network):
    assert_problem(generate(make_client(keys=())), 500, "ai_not_configured", False)
    assert len(network.calls) == 0


# ---------- several keys ----------

def used_keys(network):
    return [call.request.headers["x-api-key"] for call in network.calls]


@pytest.mark.parametrize("status", [400, 401, 402, 403, 429])
def test_next_key_is_used_and_remembered(make_client, network, status):
    client = make_client(keys=("key-1", "key-2"))
    network.post(CLAUDE_URL, status=status, json={"error": {"type": "any"}})
    network.post(CLAUDE_URL, json=claude_body(HAUS))

    assert generate(client).status_code == 200
    assert generate(client).status_code == 200
    assert used_keys(network) == ["key-1", "key-2", "key-2"]


def test_all_keys_rate_limited(make_client, network):
    client = make_client(keys=("key-1", "key-2"))
    network.post(CLAUDE_URL, status=429, headers={"retry-after": "7"}, json={"error": {"type": "rate_limit_error"}})

    response = generate(client)

    assert_problem(response, 429, "ai_rate_limited", True)
    assert response.headers["retry-after"] == "7"
    assert used_keys(network) == ["key-1", "key-2"]


def test_all_keys_rejected(client, network):
    network.post(CLAUDE_URL, status=401, json={"error": {"type": "authentication_error"}})
    assert_problem(generate(client), 500, "ai_rejected", False)


def test_the_key_never_appears_in_logs_or_errors(make_client, network, caplog):
    caplog.set_level(logging.DEBUG)
    network.post(CLAUDE_URL, status=401, json={"error": {"type": "authentication_error", "message": "very-secret"}})

    response = generate(make_client(keys=("very-secret",)))

    assert "very-secret" not in response.text
    assert "very-secret" not in caplog.text


# ---------- the other providers ----------

def test_openai(make_client, network):
    network.post("https://api.openai.com/v1/chat/completions",
                 json={"choices": [{"message": {"content": json.dumps(HAUS)}}]})

    assert generate(make_client("openai")).json()["meaning"] == "house"
    assert network.calls[0].request.headers["Authorization"] == "Bearer key-1"


def test_openai_refusal(make_client, network):
    network.post("https://api.openai.com/v1/chat/completions",
                 json={"choices": [{"message": {"content": None, "refusal": "no"}}]})
    assert_problem(generate(make_client("openai")), 422, "ai_refused", False)


def test_gemini_keeps_the_key_out_of_the_url(make_client, network):
    network.post("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent",
                 json={"candidates": [{"content": {"parts": [{"text": json.dumps(HAUS)}]}}]})

    assert generate(make_client("gemini")).json()["meaning"] == "house"
    assert network.calls[0].request.headers["x-goog-api-key"] == "key-1"
    assert "key-1" not in network.calls[0].request.url


def test_gemini_blocked_answer(make_client, network):
    network.post("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent",
                 json={"promptFeedback": {"blockReason": "SAFETY"}})
    assert_problem(generate(make_client("gemini")), 502, "ai_bad_answer", True)


@pytest.mark.parametrize("field", ["meaning", "example_sentence", "notes", "spoken_word"])
def test_invisible_characters_of_the_ai_do_not_reach_the_card(client, network, field):
    """PostgreSQL cannot store the character U+0000, so the card would fail again and again."""
    network.post(CLAUDE_URL, json=claude_body(HAUS | {field: "a\u0000b\u0007\nc"}))
    answer = client.post("/generate", json=REQUEST)
    assert answer.status_code == 200
    assert "a b c" in answer.json().values()


def test_answer_with_only_invisible_characters_is_unusable(client, network):
    network.post(CLAUDE_URL, json=claude_body(HAUS | {"meaning": "\u0000"}))
    assert client.post("/generate", json=REQUEST).json()["code"] == "ai_bad_answer"
