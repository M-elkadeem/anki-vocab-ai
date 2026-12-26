"""
Brings your approved cards from the server into Anki on this computer.

A server on the internet cannot reach your Anki, so this script connects the two: it reads which notes Anki
has, asks the server what to add, adds it, and reports back. It never changes or deletes anything in Anki.

Run it while Anki is open:  python anki-sync/anki_sync.py
"""
import base64
import getpass
import os
import sys
from urllib.parse import urlsplit

import requests

SERVER = os.environ.get("ANKI_SYNC_SERVER", "http://localhost:8081").rstrip("/")
ANKI = os.environ.get("ANKI_URL", "http://127.0.0.1:8765")
NOTE_TYPE = os.environ.get("ANKI_NOTE_TYPE", "Basic")
TAG = "anki-vocab-ai"
NOTES_PER_REQUEST = 1000


class SyncError(Exception):
    """A problem that is explained to the user."""


def anki(action, **params):
    try:
        response = requests.post(ANKI, json={"action": action, "version": 6, "params": params}, timeout=30)
        answer = response.json()
    except (requests.RequestException, ValueError) as error:
        raise SyncError("Anki does not answer. Open Anki and close its dialogs.") from error
    if answer.get("error"):
        raise SyncError(f"Anki answered: {answer['error']}")
    return answer["result"]


class Server:
    def __init__(self, url):
        host = urlsplit(url)
        if host.scheme != "https" and host.hostname not in ("localhost", "127.0.0.1"):
            raise SyncError("The address must start with https://, or your password could be read on the way.")
        self.url = url
        self.session = requests.Session()

    def request(self, method, path, **options):
        try:
            response = self.session.request(method, self.url + path, timeout=60, **options)
        except requests.RequestException as error:
            raise SyncError(f"The server {self.url} does not answer. Is it running?") from error
        if not response.ok:
            try:
                detail = response.json().get("detail")
            except ValueError:
                detail = None
            raise SyncError(f"The server answered: {detail or response.status_code}")
        return response

    def log_in(self, email, password):
        answer = self.request("POST", "/api/auth/login", json={"email": email, "password": password})
        self.session.headers["Authorization"] = "Bearer " + answer.json()["accessToken"]

    def download(self, url):
        # Always from the server that was chosen, wherever the link points.
        return self.request("GET", urlsplit(url).path).content


def read_notes():
    """All notes in Anki, in the form that the server expects."""
    ids = anki("findNotes", query="deck:*")
    notes = []
    for start in range(0, len(ids), NOTES_PER_REQUEST):
        notes += [note for note in anki("notesInfo", notes=ids[start:start + NOTES_PER_REQUEST]) if note]
    cards = [card for note in notes for card in note["cards"]]
    deck_of_card = {card: deck for deck, own in anki("getDecks", cards=cards).items() for card in own}
    return [{
        "id": note["noteId"],
        "deck": next((deck_of_card[card] for card in note["cards"] if card in deck_of_card), None),
        "fields": [field["value"] for field in sorted(note["fields"].values(), key=lambda field: field["order"])],
    } for note in notes if note["fields"]]


def missing_decks(cards, ask):
    """Asks before a new deck is created, because the name could be a typing mistake. Returns the refused ones."""
    existing = {name.lower() for name in anki("deckNames")}
    refused = set()
    for deck in sorted({card["ankiDeck"] for card in cards}):
        if deck.lower() not in existing:
            if ask(f'Anki has no deck "{deck}". Create it? (y/n) ').strip().lower() == "y":
                anki("createDeck", deck=deck)
            else:
                refused.add(deck)
    return refused


def add_card(server, card):
    for sound in card["sounds"]:
        mp3 = server.download(sound["url"])
        anki("storeMediaFile", filename=sound["fileName"], data=base64.b64encode(mp3).decode())
    front, back = anki("modelFieldNames", modelName=NOTE_TYPE)[:2]
    note_id = anki("addNote", note={
        "deckName": card["ankiDeck"],
        "modelName": NOTE_TYPE,
        "fields": {front: card["front"], back: card["back"]},
        "tags": [TAG],
        "options": {"allowDuplicate": False},
    })
    # If this last step fails, the next run finds the note in Anki and connects it. Nothing is added twice.
    server.request("POST", "/api/sync/result", json={"cardId": card["cardId"], "ankiNoteId": note_id})


def sync(server, ask=input, show=print):
    """Returns the number of cards that were added."""
    plan = server.request("POST", "/api/sync/plan", json={"notes": read_notes()}).json()
    if plan["alreadyThere"]:
        show(f"{plan['alreadyThere']} cards were in Anki already and are marked as sent now.")
    for card in plan["notSent"]:
        show(f"Not sent: {card['word']} ({card['reason']})")

    added = 0
    refused = missing_decks(plan["toAdd"], ask)
    for card in plan["toAdd"]:
        if card["ankiDeck"] in refused:
            show(f"Not sent: {card['word']} (the deck \"{card['ankiDeck']}\" does not exist)")
            continue
        try:
            add_card(server, card)
        except SyncError as error:
            show(f"Not sent: {card['word']} ({error})")
            continue
        added += 1
        show(f"Added: {card['word']} -> {card['ankiDeck']}")
    show(f"Done. {added} new cards in Anki.")
    return added


def main():
    try:
        server = Server(SERVER)
        anki("version")
        print(f"Server: {SERVER}")
        email = os.environ.get("ANKI_SYNC_EMAIL") or input("Email: ")
        server.log_in(email.strip(), getpass.getpass("Password (it stays invisible): "))
        sync(server)
    except SyncError as error:
        sys.exit(str(error))
    except KeyboardInterrupt:
        sys.exit("Stopped. You can run the script again at any time.")


if __name__ == "__main__":
    main()
