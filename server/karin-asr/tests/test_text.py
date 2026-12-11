"""Text clean-up: the owner's two complaints, as assertions."""

from __future__ import annotations

from app import condaudio
from app import text as textmod
import numpy as np


def test_arabic_letters_become_persian():
    assert textmod.normalize_persian("كتاب علي") == "کتاب علی"


def test_arabic_digits_become_ascii():
    assert textmod.normalize_persian("ساعت ٤ است") == "ساعت 4 است"


def test_space_before_punctuation_is_removed():
    assert textmod.normalize_persian("سلام ، خوبی ؟") == "سلام، خوبی؟"


def test_duplicate_sentence_is_removed_once():
    cleaned = textmod.clean("چه خبر. چه خبر.", "fa")
    assert cleaned.text == "چه خبر."
    assert cleaned.removed_duplicates == 1


def test_duplicate_sentence_with_different_punctuation_still_matches():
    cleaned = textmod.clean("امروز هوا خوب است! امروز هوا خوب است", "fa")
    assert cleaned.text.count("امروز") == 1


def test_legitimate_emphasis_is_kept():
    """Persian repeats words for emphasis; removing that would edit what the owner said."""
    assert textmod.clean("خیلی خیلی خوب بود", "fa").text == "خیلی خیلی خوب بود"


def test_repeated_tail_phrase_is_collapsed():
    cleaned = textmod.clean("سلام به همه دوستان سلام به همه دوستان", "fa")
    assert cleaned.text == "سلام به همه دوستان"
    assert cleaned.removed_duplicates >= 1


def test_dropping_consecutive_segments_keeps_disjoint_ones():
    kept, removed = textmod.drop_duplicate_segments(["سلام", "سلام", "خوبی؟"])
    assert kept == ["سلام", "خوبی؟"]
    assert removed == 1


def test_empty_text_is_empty_not_none():
    assert textmod.clean("   ", "fa").text == ""


def test_condition_reports_every_step():
    rate = 16_000
    tone = (0.1 * np.sin(2 * np.pi * 220 * np.arange(rate) / rate)).astype(np.float32)
    audio, info = condaudio.condition(tone, rate, denoise=False)
    assert audio.dtype == np.float32
    assert abs(info.duration_s - 1.0) < 0.01
    assert any("high-pass" in step for step in info.steps)
    # A -20 dBFS target must actually be reached, not merely attempted.
    assert abs(info.rms_after_dbfs - (-20.0)) < 2.0


def test_resampling_keeps_duration():
    rate = 48_000
    audio = np.zeros(rate, dtype=np.float32)
    out = condaudio.resample(audio, rate)
    assert abs(out.size - 16_000) <= 2


def test_silence_is_not_amplified_into_noise():
    audio, info = condaudio.condition(np.zeros(16_000, dtype=np.float32), 16_000, denoise=False)
    assert np.max(np.abs(audio)) == 0.0
    assert info.rms_after_dbfs <= -100


def test_short_clip_does_not_raise():
    audio, info = condaudio.condition(np.zeros(800, dtype=np.float32), 16_000, denoise=True)
    assert audio.size == 800
