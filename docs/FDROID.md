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

Builds:
  - versionName: 1.1.0
    versionCode: 2
    commit: v1.1.0
    subdir: app
    gradle:
      - yes

AutoUpdateMode: Version
UpdateCheckMode: Tags
CurrentVersion: 1.1.0
CurrentVersionCode: 2
```

## Submission

1. Merge, tag `v1.1.0` and push the tag.
2. Fork fdroiddata, add the recipe and run `fdroid lint`, `fdroid checkupdates` and `fdroid build -l de.fgna.androidllmservice`.
3. Open a merge request there.

F-Droid signs with its own key unless reproducible builds are set up. Users of a GitHub APK must uninstall it before switching, which deletes the imported models. The LocalChat network grant is bound to the LocalChat signing key and has to be given again after such a switch.
