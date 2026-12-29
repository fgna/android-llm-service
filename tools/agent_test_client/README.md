# Independent Binder smoke client

This opt-in test app is independent of LocalChat. It compiles the service's
public AIDL files, requests the normal Binder permission, advertises its CLIENT
activity for owner selection, and has **no INTERNET permission or provider config**.
A separate generated fixture signing key (under its ignored build directory)
makes it independently signed from Android LLM Service. The fixture key/password
is for local testing, never a distribution or provider credential.

Build locally, without installing or making a provider call:

```sh
./gradlew -PagentTestClient :agent-test-client:assembleDebug
```

After separate device/host authorization, install that APK and the service on an
owner-controlled test device. Open Agents → Set up agent, explicitly approve
`example.agentclient` and the displayed fingerprint, then save the validated
synthetic-only profile. In the client tap Discover, choose the named profile and
explicitly authorize the fixed synthetic prompt. The client calls
`getAgentCapabilitiesForProfile` and `generateAgentStreaming` with `[]` and null
publicQuery, displays the returned provider/model/text, and supports cancellation.
It never runs a prompt on launch or while discovering profiles.

Without a grant, or after revocation, discovery omits network profiles and calls
are denied. Uninstall/reinstall with a different signing key must remain denied
until a new owner approval. Do not remove the service manifest permission. The
service's Robolectric tests cover these decisions without a device; a real
cross-process installed-app invocation is still required for live acceptance.
