# اعمال پچ‌ها — Karin ASR fix

این زیپ سه فایل دارد:

| فایل | چه می‌کند |
|---|---|
| `karin-asr-fix.patch` | `AudioRate.kt` (جدید) + `PcmCapture.kt` (نرخ واقعی دستگاه، resample به ۱۶k، لاگ و چک سازگاری) + `whisper_jni.cpp` (`audio_ctx` متناسب با طول کلیپ) |
| `karin-timestamps.patch` | اصلاح زمان‌ها: `SegmentSpool`, `SegmentCoalescer`, `TranscriptStore`, `TranscriptionQueue`, `MemoryScreen` |
| `apply.sh` | همان دو دستور بالا، با `--check` قبل از اعمال |

## روی همان برنچ

```bash
cd path/to/Karin
git checkout arena/6c01bef3-karin
git pull                     # هر چند وقت یک‌بار ریپو جلو می‌رود

bash apply.sh                # یا: git apply --check karin-asr-fix.patch
```

اگر `git apply` گفت «patch does not apply»، یعنی خطوط `PcmCapture.kt` از زمان نوشتن پچ عوض شده‌اند.
در آن حالت:

```bash
git apply --3way karin-asr-fix.patch    # معمولاً همین کافی است
# یا
patch -p1 --fuzz=3 < karin-asr-fix.patch
```

## بعد از اعمال

```bash
./scripts/fetch-native.sh
gradle :app:assembleDebug -Pkarin.native=true
```

یک نکته: `karin-timestamps.patch` را می‌توانید جدا هم اعمال کنید؛ به بیلد native ربطی ندارد.

## تست روی گوشی (سه خط)

1. Models → `ggml-large-v3-turbo-q8_0.bin` فعال.
2. Record → زبان `fa`، `initialPrompt` را **خالی** کنید (پرامپت دوزبانه باعث تکرار جمله می‌شود).
3. Status → Diagnostic log → این دو سطر را بخوانید:

```
AUDIO recorder opened … requestedHz=16000 deviceHz=?
SPEECH window transcribed … ms=… chars=… lang=fa
```

- `deviceHz` چیزی جز `16000` → باگ نرخ واقعاً فعال بوده و پچ همان‌جا رفعش کرده است.
- `deviceHz=16000` و باز هم متن غلط → آستانهٔ VAD (‎−۳۸ dBFS) یا سطح صدای میکروفون؛ سراغ
  یافتهٔ ۵ در `karin-asr-report.md` بروید.

## اگر خواستید پچ را برگردانید

```bash
git checkout -- app/src/main/kotlin/app/karin/app/capture/ \
                app/src/main/kotlin/app/karin/app/speech/ \
                app/src/main/kotlin/app/karin/app/ui/MemoryScreen.kt \
                engine-speech/src/main/cpp/whisper_jni.cpp
rm -f app/src/main/kotlin/app/karin/app/capture/AudioRate.kt
```
