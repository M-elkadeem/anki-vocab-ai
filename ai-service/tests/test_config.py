import pytest

from app.config import load_settings


@pytest.fixture(autouse=True)
def clean_environment(monkeypatch, tmp_path):
    """The tests must not read the real key file."""
    for name in ("AI_PROVIDER", "AI_MODEL", "CLAUDE_API_KEY", "GEMINI_API_KEY", "OPENAI_API_KEY"):
        monkeypatch.delenv(name, raising=False)
    monkeypatch.setenv("API_KEY_FILE", str(tmp_path / "api_key.txt"))
    return tmp_path / "api_key.txt"


def test_claude_is_the_default():
    settings = load_settings()
    assert (settings.provider, settings.model, settings.api_keys) == ("claude", "claude-haiku-5-5", ())


def test_keys_from_the_environment_come_first_and_are_not_repeated(monkeypatch, clean_environment):
    monkeypatch.setenv("CLAUDE_API_KEY", "a, b")
    clean_environment.write_text("\ufeffb\n\n c \n", encoding="utf-8")
    assert load_settings().api_keys == ("a", "b", "c")


def test_other_provider_and_model(monkeypatch):
    monkeypatch.setenv("AI_PROVIDER", "OpenAI")
    monkeypatch.setenv("AI_MODEL", "some-model")
    monkeypatch.setenv("CLAUDE_API_KEY", "wrong-provider")
    settings = load_settings()
    assert (settings.provider, settings.model, settings.api_keys) == ("openai", "some-model", ())


def test_unknown_provider(monkeypatch):
    monkeypatch.setenv("AI_PROVIDER", "other")
    with pytest.raises(RuntimeError, match="AI_PROVIDER"):
        load_settings()


def test_keys_are_not_printed(monkeypatch):
    monkeypatch.setenv("CLAUDE_API_KEY", "very-secret")
    assert "very-secret" not in repr(load_settings())


def test_health(client):
    assert client.get("/health").json() == {
        "status": "UP", "provider": "claude", "model": "test-model", "keyConfigured": True}
