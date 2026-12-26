import json

import pytest

from .conftest import CLAUDE_URL, claude_body
from .test_generate import assert_problem

REQUEST = {
    "word": "Haus", "learningLanguage": "de", "meaningLanguage": "en", "level": "A1", "meaning": "house",
    "exampleSentence": "Das Haus ist groß.", "wordType": "noun", "notes": "das Haus, die Häuser",
}
REVISION = {
    "fits_card": True, "meaning": "house", "example_sentence": "Ich arbeite im Haus.", "word_type": "noun",
    "notes": "das Haus, die Häuser",
}


def revise(client, **changes):
    return client.post("/revise", json=REQUEST | changes)


def sent_question(network):
    return json.loads(json.loads(network.calls[0].request.body)["messages"][0]["content"])


def test_request_changes_the_card(client, network):
    network.post(CLAUDE_URL, json=claude_body(REVISION))

    response = revise(client, request="Use a sentence about work")

    assert response.json() == {
        "fitsCard": True, "meaning": "house", "exampleSentence": "Ich arbeite im Haus.", "wordType": "noun",
        "notes": "das Haus, die Häuser"}
    question = sent_question(network)
    assert question["request"] == "Use a sentence about work"
    assert question["example_sentence"] == "Das Haus ist groß."


def test_without_a_request_the_ai_writes_a_new_version(client, network):
    network.post(CLAUDE_URL, json=claude_body(REVISION))
    assert revise(client).status_code == 200
    assert "request" not in sent_question(network)


def test_request_that_is_not_about_the_card(client, network):
    network.post(CLAUDE_URL, json=claude_body(REVISION | {"fits_card": False}))
    assert revise(client, request="Who won the match?").json() == {
        "fitsCard": False, "meaning": None, "exampleSentence": None, "wordType": None, "notes": None}


def test_card_without_a_sentence_is_unusable(client, network):
    network.post(CLAUDE_URL, json=claude_body(REVISION | {"example_sentence": None}))
    assert_problem(revise(client), 502, "ai_bad_answer", True)


@pytest.mark.parametrize("request_text", ["", "  ", "x" * 301])
def test_invalid_request_costs_nothing(client, network, request_text):
    assert_problem(revise(client, request=request_text), 422, "invalid_input", False)
    assert len(network.calls) == 0
