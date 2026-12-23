# F-Droid

## Status

- All runtime dependencies come from Google Maven and Maven Central and declare Apache-2.0.
- LiteRT-LM, LiteRT and its GPU accelerator are prebuilt native libraries from Google Maven. The accelerator (`libLiteRtClGlAccelerator.so`) is the part reviewers are most likely to question.
- No tracking, advertising or Play services. The dependency metadata block is disabled.
- The app downloads nothing by itself. Users supply their own model; many models have their own, partly non-free licenses. Reviewers may ask for the `NonFreeAssets` or a similar label.
- `fastlane/metadata/android` contains the store texts in English and German.

## Draft recipe

For `metadata/de.fgna.androidllmservice.yml` in [fdroiddata](https://gitlab.com/fdroid/fdroiddata). Replace `commit` with the full hash of the release tag.

```yaml
Categories:
  - System
License: Apache-2.0
AuthorName: fgna
SourceCode: https://github.com/fgna/android-llm-service
IssueTracker: https://github.com/fgna/android-llm-service/issues
Changelog: https://github.com/fgna/android-llm-service/blob/HEAD/CHANGELOG.md

AutoName: Android LLM Service

RepoType: git
Repo: https://github.com/fgna/android-llm-service.git

Binaries: https://github.com/fgna/android-llm-service/releases/download/v%v/AndroidLlmService-%v.apk

Builds:
  - versionName: 1.1.0
    versionCode: 2
    commit: v1.1.0
    subdir: app
    gradle:
      - yes

AllowedAPKSigningKeys: <certificate fingerprint, lowercase, without colons>

AutoUpdateMode: Version
UpdateCheckMode: Tags
CurrentVersion: 1.1.0
CurrentVersionCode: 2
```

## Submission

1. Create the release key and publish the signed release `v1.1.0` as described in [RELEASING.md](RELEASING.md). F-Droid needs the APK behind `Binaries`.
2. Fork fdroiddata, add the recipe and run `fdroid lint`, `fdroid checkupdates` and `fdroid build -l de.fgna.androidllmservice`.
3. Open a merge request there.

With `Binaries` and `AllowedAPKSigningKeys` F-Droid distributes our signature, so users can switch between GitHub and F-Droid. Builds signed with another key, such as debug builds, must be uninstalled once. That deletes the imported models, and the network grant for LocalChat has to be given again if its key changes.
