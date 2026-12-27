import json
import pathlib
import sys

import pytest
import responses

sys.path.insert(0, str(pathlib.Path(__file__).parents[1]))
import anki_sync  # noqa: E402

SERVER = "https://cards.example"
CARD = {"cardId": 4, "word": "Haus", "ankiDeck": "Test", "front": "Haus [sound:a.mp3]", "back": "house",
        "sounds": [{"fileName": "a.mp3", "url": "http://other.example/api/audio/token"}]}


class FakeAnki:
    def __init__(self):
        self.decks = {"Default": [], "Test": []}
        self.notes = [{"noteId": 1, "cards": [11], "fields": {
            "Back": {"value": "dog", "order": 1}, "Front": {"value": "Hund", "order": 0}}}]
        self.actions = []
        self.error = None

    def answer(self, request):
        body = json.loads(request.body)
        action, params = body["action"], body["params"]
        self.actions.append((action, params))
        if self.error and action == "addNote":
            return 200, {}, json.dumps({"result": None, "error": self.error})
        result = {
            "findNotes": lambda: [note["noteId"] for note in self.notes] + [99],
            "notesInfo": lambda: self.notes + [{}],
            "getDecks": lambda: {"Test": params["cards"]},
            "deckNames": lambda: list(self.decks),
            "createDeck": lambda: 5,
            "modelFieldNames": lambda: ["Front", "Back"],
            "storeMediaFile": lambda: params["filename"],
            "addNote": lambda: 77,
        }[action]()
        return 200, {}, json.dumps({"result": result, "error": None})

    def calls(self, name):
        return [params for action, params in self.actions if action == name]


@pytest.fixture
def world():
    with responses.RequestsMock(assert_all_requests_are_fired=False) as network:
        fake = FakeAnki()
        network.add_callback(responses.POST, anki_sync.ANKI, callback=fake.answer)
        network.get(SERVER + "/api/audio/token", body=b"mp3")
        network.post(SERVER + "/api/sync/result", status=204)
        fake.network = network
        yield fake


def run(world, to_add=(), not_sent=(), already=0, answer="n"):
    world.network.post(SERVER + "/api/sync/plan", json={
        "toAdd": list(to_add), "notSent": list(not_sent), "alreadyThere": already})
    lines = []
    added = anki_sync.sync(anki_sync.Server(SERVER), ask=lambda question: answer, show=lines.append)
    return added, "\n".join(lines)


def sent(world, path):
    return [json.loads(call.request.body) for call in world.network.calls if call.request.url == SERVER + path]


def test_adds_the_card_with_sound_and_reports_back(world):
    added, _ = run(world, [CARD])
    assert added == 1
    assert sent(world, "/api/sync/plan") == [{"notes": [{"id": 1, "deck": "Test", "fields": ["Hund", "dog"]}]}]
    assert world.calls("storeMediaFile") == [{"filename": "a.mp3", "data": "bXAz"}]
    note = world.calls("addNote")[0]["note"]
    assert note["deckName"] == "Test"
    assert note["fields"] == {"Front": "Haus [sound:a.mp3]", "Back": "house"}
    assert note["options"] == {"allowDuplicate": False}
    assert sent(world, "/api/sync/result") == [{"cardId": 4, "ankiNoteId": 77}]


def test_only_reads_and_adds(world):
    run(world, [CARD | {"ankiDeck": "New"}], answer="y")
    assert {action for action, _ in world.actions} == {
        "findNotes", "notesInfo", "getDecks", "deckNames", "createDeck", "modelFieldNames", "storeMediaFile", "addNote"}


def test_new_deck_only_after_a_yes(world):
    added, text = run(world, [CARD | {"ankiDeck": "Tset"}], answer="n")
    assert added == 0
    assert "does not exist" in text
    assert not world.calls("createDeck") and not world.calls("addNote")


def test_problem_with_one_card_is_not_reported_as_success(world):
    world.error = "cannot create note because it is a duplicate"
    added, text = run(world, [CARD])
    assert added == 0
    assert "duplicate" in text
    assert sent(world, "/api/sync/result") == []


def test_shows_what_the_server_left_out(world):
    _, text = run(world, not_sent=[{"cardId": 5, "word": "Hund", "reason": "Anki already has it"}], already=2)
    assert "Not sent: Hund (Anki already has it)" in text
    assert text.startswith("2 cards were in Anki already")


def test_password_is_never_sent_without_encryption():
    with pytest.raises(anki_sync.SyncError, match="https"):
        anki_sync.Server("http://cards.example")
    anki_sync.Server("http://localhost:8081")


def test_error_of_the_server_is_shown(world):
    world.network.post(SERVER + "/api/auth/login", status=401, json={"detail": "Wrong email or password"})
    with pytest.raises(anki_sync.SyncError, match="Wrong email or password"):
        anki_sync.Server(SERVER).log_in("a@example.com", "x")
