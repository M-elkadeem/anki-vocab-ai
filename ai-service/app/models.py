"""The shape of the requests and responses. The JSON uses camelCase, like the Java backend."""

import re
import unicodedata
from enum import StrEnum
from typing import Annotated

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, StringConstraints
from pydantic.alias_generators import to_camel


class Level(StrEnum):
    A1 = "A1"
    A2 = "A2"
    B1 = "B1"
    B2 = "B2"
    C1 = "C1"
    C2 = "C2"


class WordType(StrEnum):
    NOUN = "noun"
    VERB = "verb"
    ADJECTIVE = "adjective"
    ADVERB = "adverb"
    PRONOUN = "pronoun"
    PREPOSITION = "preposition"
    CONJUNCTION = "conjunction"
    INTERJECTION = "interjection"
    ARTICLE = "article"
    NUMBER = "number"
    PHRASE = "phrase"
    OTHER = "other"


def _one_line(value: str) -> str:
    """Line breaks and control characters have no place in a word or a sentence."""
    value = re.sub(r"\s+", " ", value).strip()
    if any(unicodedata.category(char) == "Cc" for char in value):
        raise ValueError("contains a character that is not allowed")
    if not any(char.isalnum() for char in value):
        raise ValueError("must contain letters or digits")
    return value


LanguageCode = Annotated[str, StringConstraints(pattern=r"^[a-z]{2,3}(-[A-Za-z0-9]{2,8})?$")]


class ApiModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, validate_by_name=True)


class GenerateRequest(ApiModel):
    # The length limits protect the AI credit: nobody can send a whole page of text.
    word: Annotated[str, Field(max_length=100, examples=["Haus"]), AfterValidator(_one_line)]
    learning_language: LanguageCode = Field(examples=["de"])
    meaning_language: LanguageCode = Field(examples=["en"])
    level: Level = Field(examples=["A1"])


class GenerateResponse(ApiModel):
    """If knownWord is false, only `suggestion` can have a value."""

    known_word: bool
    suggestion: str | None = Field(default=None, description="The word that was probably meant")
    meaning: str | None = None
    example_sentence: str | None = None
    word_type: WordType | None = None
    notes: str | None = Field(default=None, description="For example: das Haus, die Häuser")
    spoken_word: str | None = Field(default=None, description="The text for the word's audio: das Haus")


class ReviseRequest(ApiModel):
    """The current card. Without `request`, the AI writes a new version by itself."""

    word: Annotated[str, Field(max_length=100, examples=["Haus"]), AfterValidator(_one_line)]
    learning_language: LanguageCode = Field(examples=["de"])
    meaning_language: LanguageCode = Field(examples=["en"])
    level: Level = Field(examples=["A1"])
    meaning: str | None = Field(default=None, max_length=500, examples=["house"])
    example_sentence: str | None = Field(default=None, max_length=1000, examples=["Das Haus ist groß."])
    word_type: str | None = Field(default=None, max_length=30, examples=["noun"])
    notes: str | None = Field(default=None, max_length=1000, examples=["das Haus, die Häuser"])
    request: Annotated[str, Field(max_length=300), AfterValidator(_one_line)] | None = Field(
        default=None, examples=["Use a sentence about work"])


class ReviseResponse(ApiModel):
    """If fitsCard is false, the request was not about this card and nothing else has a value."""

    fits_card: bool
    meaning: str | None = None
    example_sentence: str | None = None
    word_type: WordType | None = None
    notes: str | None = None


class AudioRequest(ApiModel):
    text: Annotated[str, Field(max_length=1000, examples=["das Haus"]), AfterValidator(_one_line)]
    language: LanguageCode = Field(examples=["de"])


class HealthResponse(ApiModel):
    status: str
    provider: str
    model: str
    key_configured: bool
