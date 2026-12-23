# Releasing Android LLM Service

This project currently uses Git tags and GitHub Releases to mark stable versions.

## Before tagging

1. Make sure the intended release commit is on `main`.
2. Confirm CI is green.
3. Run locally if possible:

```bash
./gradlew test
./gradlew assembleDebug
```

4. Verify the management UI starts and the active model can be queried.
5. Verify Binder/AIDL compatibility for existing clients.
6. Review `README.md`, `SECURITY.md`, and `docs/CLIENT_INTEGRATION.md` for release-relevant changes.

## Versioning

Use semantic versioning where practical:

- patch: fixes with no Binder/AIDL compatibility break
- minor: additive features and compatible API additions
- major: intentional compatibility breaks that require client migration

The first public stable release should be tagged `v1.0.0` once the public repository state is confirmed.

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, move the changelog section to the new version and add `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`.

## F-Droid

See [`FDROID.md`](FDROID.md) for the build recipe and the submission steps.

## Release key (once)

Every release must be signed with the same key. Without it, existing installations can never be updated again, so keep a backup of the file and its password outside GitHub.

Run this on a trusted computer with a JDK and the GitHub CLI:

```bash
umask 077
keytool -genkeypair -keystore android-llm-service-release.jks -storetype PKCS12 -alias release \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=AndroidLlmService"
base64 < android-llm-service-release.jks | tr -d '\n' | gh secret set RELEASE_KEYSTORE_BASE64 --repo fgna/android-llm-service
gh secret set RELEASE_KEYSTORE_PASSWORD --repo fgna/android-llm-service
keytool -list -v -keystore android-llm-service-release.jks -alias release \
  | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f'
```

The last command prints the certificate fingerprint for `AllowedAPKSigningKeys` in the F-Droid recipe.

## Signed release

Publishing a GitHub Release for a `v*` tag starts `.github/workflows/release.yml`. It tests, builds, signs and attaches `AndroidLlmService-<version>.apk`. A separate job signs, so build and test code never sees the key. A release created by another workflow does not start it; run it by hand from the Actions tab with the tag.

## Reproducible builds

F-Droid builds the app itself and publishes our signed APK only if both are identical. Users can then switch between GitHub and F-Droid without losing data. To check a release:

1. Build the tag with `./gradlew assembleRelease` in two different directories; the unsigned APKs must have the same SHA-256.
2. Run `apksigcopier compare <signed>.apk --unsigned app-release-unsigned.apk`.

The signing options in the workflow matter: the older v1 signature adds files to the APK and breaks this check. The unsigned APKs came out identical on 2026-12-23 with JDK 21 on one Linux machine. A build with the JDK 17 of the workflow has not been compared with that yet.

## Tag and release

Create an annotated tag from the release commit and push it:

```bash
git checkout main
git pull
git tag -a v1.0.0 -m "Android LLM Service v1.0.0"
git push origin v1.0.0
```

Then create a GitHub Release from that tag, which also builds and attaches the signed APK. Use concise release notes covering user-visible changes, compatibility notes, security changes, and known limitations.

Do not publish signing keys, keystores, model files, local configuration, or credentials as release assets.
