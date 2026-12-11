# سرور تشخیص گفتار کارین

این پوشه یک سرویس کامل است: صدا را می‌گیرد، نویز را کم می‌کند، با مدل بزرگ ویسپر تبدیل می‌کند و متن
فارسیِ تمیز برمی‌گرداند. گوشی دیگر لازم نیست مدل را روی خودش اجرا کند، پس نه داغ می‌شود و نه متن
تقریبی می‌سازد.

- مدل: `faster-whisper` (همان ویسپر، پیاده‌سازی سریع‌تر CTranslate2)
- نویزگیری: کاهش نویز طیفی (always) + DeepFilterNet3 اگر نصب باشد
- API: سازگار با OpenAI → `POST /v1/audio/transcriptions`
- احراز هویت: `Authorization: Bearer <KARIN_TOKEN>`

> **وضعیت صادقانه:** کد سرویس نوشته و تست واحد شده است (۲۰ تست، همه سبز) ولی **روی سرور شما اجرا
> نشده** — محیط توسعه من به اینترنت آزاد دسترسی ندارد و نمی‌تواند به `3.138.187.37` وصل شود. دستورهای
> زیر را خودت یک بار اجرا کن؛ اگر جایی خطا داد، خروجی همان دستور را بفرست.

---

## ۱. نصب، در سه دستور

روی سرور، به‌عنوان root، همین یک خط (فایل‌ها از همان مخزن گیت‌هاب گرفته می‌شوند، چون سرور اینترنت دارد):

```bash
cd /opt && curl -fsSL https://codeload.github.com/minam67889-bit/Karin/tar.gz/b726361 \
  | tar xz --strip-components=1 --wildcards '*/server/karin-asr/*' \
  && cd server/karin-asr && chmod +x *.sh && ./install.sh
```

اگر ترجیح می‌دهی از کامپیوتر خودت کپی کنی:

```bash
scp -r server/karin-asr root@3.138.187.37:/opt/karin-asr
ssh root@3.138.187.37 'cd /opt/karin-asr && chmod +x *.sh && ./install.sh'
```

`install.sh` این کارها را می‌کند و هر تصمیمی را چاپ می‌کند:

1. اگر داکر نباشد نصب می‌کند؛
2. مقدار RAM و تعداد CPU را می‌خواند و مدل مناسب را انتخاب می‌کند؛
3. یک توکن تصادفی می‌سازد و در `.env` می‌نویسد (۶۰۰ = فقط root)؛
4. اگر GPU باشد، حالت `float16` را روشن می‌کند؛
5. سرویس را بالا می‌آورد و تا آماده شدن مدل صبر می‌کند (بار اول چند دقیقه دانلود)؛
6. در پایان آدرس، توکن و مدل را چاپ می‌کند — همان چیزی که باید در برنامه وارد کنی.

## ۲. یک درِ بسته که هیچ اسکریپتی باز نمی‌کند

اگر `selftest.sh` روی خود سرور موفق شد ولی گوشی وصل نشد، تقریباً همیشه **Security Group** در AWS است،
نه فایروال سیستم:

> AWS Console → EC2 → Instances → (سرور) → Security → Security groups →
> Edit inbound rules → Add rule: **Custom TCP، port 8080، Source: My IP** (یا هر جایی که از آن وصل می‌شوی)

`0.0.0.0/0` هم کار می‌کند ولی درِ سرویس را به کل اینترنت باز می‌کند؛ توکن جلوی استفاده را می‌گیرد،
ولی بهتر است بسته به IP خودت باشد.

## ۳. آزمایش بدون گوشی

```bash
cd /opt/karin-asr
sudo ./selftest.sh                 # فقط سلامتی سرویس
sudo ./selftest.sh sample.wav      # یک فایل واقعی فارسی: متن + زمان + ضریب زمان‌واقعی
sudo ./bench.sh sample.wav         # مقایسه fast و careful
```

خروجی مورد انتظار در حالت سالم:

```
health: {"status":"ready","ready":true,"model":"large-v3-turbo","device":"cpu","compute":"int8",...}
text      : چه خبر
detected  : fa (0.98)
audio     : 6.51 s
wall clock: 3.40 s  → real-time factor 0.52x
```

اگر متن «چه خاما» بود، فایل را نگه دار و همان را با `DENOISE_IMPL=deepfilter` و مدل بزرگ‌تر امتحان کن؛
تفاوت را در همان خروجی می‌بینی.

## ۴. وصل کردن برنامه

در تب **Record**، کارت «Recognition server (recommended)»:

| فیلد | مقدار |
|---|---|
| Address | `http://3.138.187.37:8080` |
| Token | همان `KARIN_TOKEN` که `install.sh` چاپ کرد |

بعد **Use the server** و بعد **Test server**. اگر «server answered in N ms · model …» دیدی، آماده است.
از آن لحظه، دکمه‌ی Transcribe صدا را به سرور می‌فرستد و متن برمی‌گرداند؛ اگر سرور در دسترس نباشد،
پنجره «pending» می‌ماند و دلیلش نوشته می‌شود — هیچ‌وقت بی‌صدا به ویسپر گوشی برنمی‌گردد.

## ۵. انتخاب مدل و سرعت

| مدل | RAM لازم (تقریبی) | کیفیت فارسی | سرعت روی ۲ vCPU |
|---|---|---|---|
| `small` | ~1 GB | ضعیف | سریع‌تر از زمان واقعی |
| `medium` | ~2 GB | قابل قبول | حدود زمان واقعی |
| `large-v3-turbo` | ~2.5 GB | خوب | ۱.۵ تا ۳ برابر کندتر از زمان واقعی |
| `large-v3` | ~3.5 GB | بهترین | ۴ تا ۶ برابر کندتر از زمان واقعی |

`large-v3-turbo` پیش‌فرض است چون روی یک سرور ۲ هسته‌ای پاسخ می‌دهد. اگر GPU داری، `large-v3` با
`float16` هم دقیق‌تر است و هم چند برابر سریع‌تر از زمان واقعی.

## ۶. اگر مشکلی بود

| نشانه | معنی | کار |
|---|---|---|
| `401` | توکن غلط | توکن `.env` و توکن برنامه را یکی کن؛ `sudo docker compose restart` |
| `nothing is listening` | سرویس بالا نیست یا پورت بسته است | `sudo docker compose ps` و سپس Security Group |
| `the model is still loading` | `install.sh` تمام شده ولی مدل هنوز لود نشده | `sudo docker compose logs -f` |
| `503 busy` | یک درخواست دیگر در حال تبدیل است | طبیعی است؛ `MAX_PARALLEL` را بالا ببر (فقط با GPU) |
| `empty transcript` | صدا واقعاً سکوت است | فایل را در تب Status بررسی کن |
| متن تکراری می‌شود | نسخه‌ی قدیمی | `docker compose build --no-cache && docker compose up -d` |

## ۷. امنیت

- توکن در `.env` (۶۰۰) است و در لاگ نوشته نمی‌شود؛ لاگ فقط حجم، مدت، زبان و طول متن را می‌نویسد.
- سرویس بدون توکن **بالا نمی‌آید** (اگر `KARIN_TOKEN` خالی باشد، عمداً کرش می‌کند).
- HTTP بدون TLS است چون آدرس فعلی یک IP است. اگر دامنه گرفتی، جلوی سرویس Caddy بگذار:
  `caddy reverse-proxy --from asr.example.com --to 127.0.0.1:8080` و در برنامه `https://…` بگذار؛
  بعد از آن می‌توانی `cleartextTrafficPermitted="false"` را در `network_security_config.xml` روشن کنی.
- صدا روی سرور ذخیره **نمی‌شود**؛ فقط در حافظه پردازش می‌شود.

## ۸. ساختار پوشه

```
server/karin-asr/
├── app/main.py           # API، احراز هویت، صف، لاگ
├── app/asr.py            # موتور faster-whisper و تنظیماتی که روی گوشی جواب نداد
├── app/condaudio.py      # high-pass، کاهش نویز، DeepFilterNet، نرمال‌سازی سطح
├── app/text.py           # اعداد و حروف فارسی، حذف جمله تکراری (نه تکرار عمدی)
├── tests/                # ۲۰ تست بدون نیاز به مدل (KARIN_ASR_DRY_RUN)
├── install.sh selftest.sh bench.sh
├── Dockerfile docker-compose.yml docker-compose.gpu.yml
└── .env.example
```

تست‌ها را حتی روی لپ‌تاپ هم می‌شود اجرا کرد:

```bash
python3 -m venv .venv && . .venv/bin/activate && pip install -r requirements-dev.txt
python3 -m pytest -q
```
