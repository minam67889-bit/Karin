# Release signing — current state

**The key is not in git.** `karin-release.p12` and `SIGNING_KEY.txt` in this folder are git-ignored,
and they do not survive a fresh checkout or a rebuilt development environment. They were regenerated
on 2026-12-09 (previous copies were lost when the workspace was reset — no signed APK had ever been
produced with them, so nothing installed depends on the old certificate).

| File | What it is | In git |
|---|---|---|
| `karin-release.p12` | PKCS#12, RSA 4096, `CN=Karin Personal, O=Karin, C=IR`, valid to 2056-12-02, alias `karin` | no |
| `keystore.properties` | the same passwords/filename, for local `gradle :app:assembleRelease` | no |
| `SIGNING_KEY.txt` | one line: base64 of `{"keystore": …, "storePassword": …, "keyPassword": …, "alias": "karin"}` — exactly what the `SIGNING_KEY` Actions secret must contain | no |
| `keystore.sha256` | sha256 of the `.p12`, so any future copy can be checked | no |
| `karin-release.p12.enc` | the same keystore, AES-256-CBC (PBKDF2-SHA256, 200k iterations) under the store password — so the key survives a wiped workspace without ever being readable from the repository | **yes** |

## Recovering the key from git (when this folder is gone again)

The `.enc` file is useless without the password, and the password lives in the `SIGNING_KEY` secret
(`storePassword` inside the JSON blob). With it:

```bash
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -md sha256 \
  -in signing/karin-release.p12.enc -out signing/karin-release.p12 -pass pass:<storePassword>
sha256sum -c signing/keystore.sha256      # must print OK before using it
```

That is the difference between "the key is backed up" and "the key is gone": the encrypted copy is in
git, the password is in the secret, and neither alone is enough.

## The one action only the owner can take

`SIGNING_KEY` accepts two shapes. Either works; the second is what is set up now:

```bash
# long form: keystore + passwords in one blob (needs the file)
cat signing/SIGNING_KEY.txt | gh secret set SIGNING_KEY

# short form: the keystore passphrase alone (44 characters) — decrypts the committed .enc
gh secret set SIGNING_KEY      # paste signing/keystore.properties → storePassword
```

The short form is enough because `karin-release.p12.enc` is in git and `build.yml` decrypts it with
`$SIGNING_KEY`, then verifies it against `keystore.sha256` before Gradle ever sees it.

A 51-character secret cannot be a keystore (a PKCS#12 is ~4 KB → ~5.7 KB base64, and this blob is
~7.8 KB). The build proves whether it worked: `signing-report.txt` on the `ci-logs` branch and the run
summary show the certificate and `Verified using v2/v3 scheme`. An unsigned release APK is labelled
`-release-UNSIGNED.apk` on purpose (KI-32).

## Backups — three copies, none of them this folder

1. Password manager attachment, 2. USB stick, 3. a printed QR/paper. Without the `.p12` and its
passwords, an installed Karin can never be updated; the only exit is uninstall, which destroys the
encrypted database.
