"""Text clean-up after recognition.

Two separate jobs, deliberately in one place so they can be unit-tested without a model:

1. **Persian written correctly.** Whisper's Persian output arrives with Arabic `ي`/`ك`, Latin commas,
   ZWNJ missing between prefix and stem, and spaces before punctuation. None of that is a recognition
   error, but it makes search, embeddings and copy-paste worse, and the owner reads this text.
2. **Duplicate removal.** This is the owner's «دو بار مینویسه» (it writes what I say twice). Whisper
   loops when a window is mostly silence or when the same audio appears in two overlapping windows:
   the same sentence, or the same segment, comes out two or three times. Removing an *identical*
   consecutive sentence is safe; removing "repeated words" in general is not, because Persian uses
   repetition for emphasis («خیلی خیلی خوب»).

Everything here is conservative: when in doubt, the text is left alone.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field

# Arabic letters that Persian writes differently. Whisper emits the Arabic code points.
ARABIC_TO_PERSIAN = {
    "\u064a": "\u06cc",   # ي → ی
    "\u0643": "\u06a9",   # ك → ک
    "\u0629": "\u0647",   # ة → ه
    "\u0649": "\u06cc",   # ى → ی
    "\u06c0": "\u0647",   # ۀ → ه (kept simple on purpose: هٔ needs a combining mark)
}

ARABIC_INDIC = {chr(0x0660 + i): str(i) for i in range(10)}
PERSIAN_INDIC = {chr(0x06F0 + i): str(i) for i in range(10)}

SENTENCE_BREAK = re.compile(r"(?<=[.!?؟…\)])\s+")
MULTISPACE = re.compile(r"[ \t\u00a0]+")

# Punctuation that never takes a space before it in Persian or English.
NO_SPACE_BEFORE = "،؛:,.!?؟…»)"
# …and never after it, except in the middle of a number like 3.14.
NO_SPACE_AFTER = "«("


@dataclass
class Cleaned:
    text: str
    removed_duplicates: int = 0
    notes: list[str] = field(default_factory=list)


def normalize_persian(text: str) -> str:
    """Letters, digits, spacing and punctuation — never the words themselves."""
    out = []
    for character in text:
        if character in ARABIC_TO_PERSIAN:
            out.append(ARABIC_TO_PERSIAN[character])
        elif character in ARABIC_INDIC:
            out.append(ARABIC_INDIC[character])
        elif character in PERSIAN_INDIC:
            out.append(PERSIAN_INDIC[character])
        else:
            out.append(character)
    text = "".join(out)
    text = text.replace("\u200c ", "\u200c").replace(" \u200c", "\u200c")
    text = MULTISPACE.sub(" ", text).strip()
    for mark in NO_SPACE_BEFORE:
        text = text.replace(f" {mark}", mark)
    for mark in NO_SPACE_AFTER:
        text = text.replace(f"{mark} ", mark)
    # A comma or full stop with no space after it is a run-together sentence; leave numbers alone.
    text = re.sub(r"([،؛:؟…])(?=[^\s\d])", r"\1 ", text)
    text = re.sub(r"(?<=[^\s\d])([.!?])(?=[^\s\d])", r"\1 ", text)
    return MULTISPACE.sub(" ", text).strip()


def _key(sentence: str) -> str:
    """Comparison key: case, punctuation and spacing ignored, so near-identical repeats still match."""
    return re.sub(r"[\W_\u200c]+", "", sentence).lower()


def drop_duplicate_sentences(text: str) -> Cleaned:
    """Removes *consecutive identical* sentences — the shape whisper's looping takes."""
    sentences = [part for part in SENTENCE_BREAK.split(text) if part.strip()]
    if len(sentences) < 2:
        return Cleaned(text=text.strip())
    kept: list[str] = []
    removed = 0
    for sentence in sentences:
        if kept and _key(sentence) and _key(sentence) == _key(kept[-1]):
            removed += 1
            continue
        kept.append(sentence.strip())
    return Cleaned(text=" ".join(kept), removed_duplicates=removed)


def drop_duplicate_segments(segments: list[str]) -> tuple[list[str], int]:
    """Drops consecutive segments whose text is identical (faster-whisper does this on silence)."""
    kept: list[str] = []
    removed = 0
    for segment in segments:
        if kept and _key(segment) and _key(segment) == _key(kept[-1]):
            removed += 1
            continue
        kept.append(segment)
    return kept, removed


def drop_repeated_tail(text: str, min_words: int = 3) -> Cleaned:
    """Removes a phrase repeated at the very end («... سلام بر همه سلام بر همه»).

    Only *adjacent, identical* word sequences of at least [min_words] words are collapsed, and only at
    the tail, where whisper's repetition actually happens. Emphasis inside a sentence is untouched.
    """
    words = text.split()
    removed = 0
    while len(words) >= 2 * min_words:
        tail_needs = True
        for size in range(min(len(words) // 2, 12), min_words - 1, -1):
            if words[-size:] == words[-2 * size:-size]:
                words = words[:-size]
                removed += 1
                tail_needs = False
                break
        if tail_needs:
            break
    return Cleaned(text=" ".join(words), removed_duplicates=removed)


def clean(text: str, language: str | None = None) -> Cleaned:
    """The whole chain, in the order that removes most without touching what was said."""
    if not text or not text.strip():
        return Cleaned(text="")
    notes: list[str] = []
    result = text.strip()
    if language in (None, "", "fa", "auto"):
        normalized = normalize_persian(result)
        if normalized != result:
            notes.append("persian normalisation applied")
        result = normalized
    removed = 0
    first = drop_duplicate_sentences(result)
    removed += first.removed_duplicates
    result = first.text
    tail = drop_repeated_tail(result)
    removed += tail.removed_duplicates
    result = tail.text
    if removed:
        notes.append(f"{removed} repeated sentence(s) removed")
    result = normalize_persian(result) if language in (None, "", "fa", "auto") else MULTISPACE.sub(" ", result).strip()
    return Cleaned(text=result, removed_duplicates=removed, notes=notes)
