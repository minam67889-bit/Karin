# Release signing key — local only

`karin-release.p12` and `keystore.properties` in this folder are **not** in git (`.gitignore`).
They were generated here and never leave your machine except through the commands below.

Why not in the repository: the repository is public. A signing key in a public repo means anyone can
sign an APK that Android will happily install over yours.

## Move it into GitHub Secrets (recommended)

Run this once, from the repository root, on a machine that has this folder:

```bash
# 1) keystore, base64 encoded
gh secret set ANDROID_KEYSTORE_BASE64 --body "$(base64 -w0 signing/karin-release.p12)"

# 2) the three values from signing/keystore.properties
gh secret set ANDROID_KEY_PASSWORD    --body "$(grep '^keyPassword='   signing/keystore.properties | cut -d= -f2-)"
gh secret set ANDROID_KEYSTORE_PASSWORD --body "$(grep '^storePassword=' signing/keystore.properties | cut -d= -f2-)"
gh secret set ANDROID_KEY_ALIAS --body "karin"
```

After that, delete the local copies if you like — but **keep a backup**: losing this key means you can
never update the app again on a phone that already has it installed.

## How the build uses it

`app/build.gradle.kts` reads, in order:

1. environment variables (`KARIN_KEYSTORE_BASE64` / `KARIN_KEYSTORE_PASSWORD` / `KARIN_KEY_PASSWORD` /
   `KARIN_KEY_ALIAS`) — what CI provides from secrets;
2. `signing/keystore.properties` — what a local build uses;
3. otherwise the release build is unsigned and the build fails with a clear message.

**Certificate validity: 30 years.** This key is intended to sign the same app for a long time; the
signature is what Android uses to accept updates, so it must never be regenerated casually.
