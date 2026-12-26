from types import SimpleNamespace

import pytest
from gtts import gTTS
from gtts.tts import gTTSError


@pytest.fixture
def voice(monkeypatch):
    """Replaces the call to Google and records what would be spoken."""
    spoken = []

    def write(self, file):
        spoken.append((self.text, self.lang))
        file.write(b"mp3-data")

    monkeypatch.setattr(gTTS, "write_to_fp", write)
    return spoken


def test_returns_an_mp3(client, voice):
    response = client.post("/audio", json={"text": "das Haus", "language": "de"})

    assert response.status_code == 200
    assert response.headers["content-type"] == "audio/mpeg"
    assert response.content == b"mp3-data"
    assert voice == [("... das Haus", "de")]


def test_language_without_a_voice(client, voice):
    response = client.post("/audio", json={"text": "hello", "language": "xx"})
    assert response.status_code == 422
    assert response.json()["code"] == "audio_language_not_supported"
    assert voice == []


@pytest.mark.parametrize("text", ["", "...", "x" * 1001])
def test_invalid_text(client, voice, text):
    response = client.post("/audio", json={"text": text, "language": "de"})
    assert response.json()["code"] == "invalid_input"
    assert voice == []


@pytest.mark.parametrize(("upstream", "status", "code"), [
    (429, 429, "audio_rate_limited"), (500, 503, "audio_unavailable"), (None, 503, "audio_unavailable")])
def test_voice_service_problems(client, monkeypatch, upstream, status, code):
    def fail(self, file):
        error = gTTSError("failed")
        error.rsp = SimpleNamespace(status_code=upstream) if upstream else None
        raise error

    monkeypatch.setattr(gTTS, "write_to_fp", fail)
    response = client.post("/audio", json={"text": "das Haus", "language": "de"})
    assert response.status_code == status
    assert response.json()["code"] == code
    assert response.json()["retryable"] is True


def test_unexpected_error_hides_the_details(client, monkeypatch):
    def fail(self, file):
        raise RuntimeError("internal detail")

    monkeypatch.setattr(gTTS, "write_to_fp", fail)
    response = client.post("/audio", json={"text": "das Haus", "language": "de"})
    assert response.status_code == 500
    assert "internal detail" not in response.text
