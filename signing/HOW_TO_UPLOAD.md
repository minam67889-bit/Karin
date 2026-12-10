# Putting the release key into GitHub Actions

The key lives in this folder as `karin-release.p12` (PKCS#12, RSA 4096, `CN=Karin Personal`,
valid until 2056). **Nothing in this folder is in git** — the repository is public. Keep two copies
of `karin-release.p12` off the machine (USB stick, password manager attachment, printed QR). Without
it you cannot ship an update to an installed app, ever.

## The one-secret way (what is set up now)

`SIGNING_KEY.txt` contains a single base64 blob holding the keystore **and** its passwords, because
GitHub Actions secrets are written once and a missing password secret would produce an APK that
silently fails to sign.

```bash
gh secret set SIGNING_KEY < signing/SIGNING_KEY.txt
```

That is all CI needs. `app/build.gradle.kts` accepts `SIGNING_KEY` in three shapes: this blob, the raw
base64 of the `.p12` alone, or a base64 properties blob.

## The four-secret way (equivalent, if you prefer separation)

```bash
base64 -w0 signing/karin-release.p12 | gh secret set KARIN_KEYSTORE_BASE64
gh secret set KARIN_KEYSTORE_PASSWORD      # value: storePassword in signing/keystore.properties
gh secret set KARIN_KEY_PASSWORD           # value: keyPassword in signing/keystore.properties
gh secret set KARIN_KEY_ALIAS              # value: karin
```

Individual secrets win over the blob when both exist, which makes rotating one of them painless.

## How you know it worked

The build writes `signing-report.txt` (output of `apksigner verify --print-certs`) to the `ci-logs`
branch and to the run's step summary. A signed build shows the certificate digest and
`Verified using v2 scheme: true`, `v3 scheme: true`. The `apk-latest` release then carries
`karin-m1-<sha>-release.apk` next to the debug APK.

If that file is missing, the release APK was built unsigned — install it once and every future update
will be refused with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, so do not skip this check.

## Local builds

Without the secrets, put the same values in `signing/keystore.properties` (already generated here) and
run `gradle :app:assembleRelease`. Without either, the release variant is left unsigned and a debug
APK still builds — that is deliberate, so a missing key never blocks development.
