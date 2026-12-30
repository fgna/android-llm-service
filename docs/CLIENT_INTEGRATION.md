# Client integration

Android LLM Service is designed to be consumed as a separately installed Android app. Client projects should depend on the Binder/AIDL contract, not on the service source tree.

## Service identity

```text
Package:    de.fgna.androidllmservice
Action:     de.fgna.androidllmservice.BIND
Permission: de.fgna.androidllmservice.permission.BIND_LLM_SERVICE
```

A client should query for the package before binding and handle the service being missing or unavailable.

## AIDL contract

Clients currently need matching copies of these AIDL files:

```text
app/src/main/aidl/de/fgna/androidllmservice/ILlmService.aidl
app/src/main/aidl/de/fgna/androidllmservice/ILlmCallback.aidl
app/src/main/aidl/de/fgna/androidllmservice/ILlmResultCallback.aidl
app/src/main/aidl/de/fgna/androidllmservice/ILlmStreamCallback.aidl
```

The service currently exposes:

```aidl
boolean isModelReady();
String getActiveModelName();
void generate(String prompt, ILlmCallback callback);
void generateWithImage(String prompt, in ParcelFileDescriptor image, ILlmCallback callback);
```

`generateWithImage` transfers the image through a file descriptor. Clients should close their local descriptor when ownership/lifecycle permits and should not assume the service keeps access after the request completes.

### Streaming and model selection (API version 2)

```aidl
int getApiVersion();
String getModelsJson();
void generateStreaming(String requestId, String profileId, String modelId, String prompt, ILlmStreamCallback callback);
boolean cancelRequest(String requestId);
```

`getApiVersion()` returns 0 on services older than 1.1.0; call the other version 2 methods only for a value of 2 or more. `getModelsJson()` returns `[{"id","name","sizeBytes","active"}]`. The owner can rename a model, so store the `id`. An empty `modelId` uses the active model, any other value is valid for the `on-device` profile only. Switching models reloads the runtime, which takes several seconds.

`onToken` delivers text deltas, followed by exactly one `onSuccess` (with the complete text) or `onError`. Network profiles stream if the server supports it, otherwise the whole answer arrives as one delta. The text in `onSuccess` is authoritative; for the agent it can differ from the deltas. The service cancels requests whose client process dies.

### Network profiles

`getProviderProfilesJson()` lists the profiles a client may use. Beside `on-device`, `lan` and `agent` it contains one profile for every further server the owner offers, with an ID such as `lan-1a2b3c4d-5e6f` and the name of the server as `label`. Use it like `lan`. IDs stay the same when a server is renamed and are never reused. A profile can disappear when the owner removes the server or stops offering it; requests then fail with `UNKNOWN_PROVIDER`. Never replace a missing profile with another one without asking the user.

### Several agents (API version 4)

```aidl
String getAgentCapabilitiesForProfile(String profileId);
```

Each profile has a `type` (`model` or `agent`) and the name of its `server` (empty for `on-device`). Services older than version 4 omit both; there `agent` is the only agent. All agent methods accept any profile with type `agent`, and `getAgentCapabilitiesJson()` stands for the profile `agent`. Show the server before sending, and do not pass a conversation from one agent to another without asking the user.

### Thinking per request (API version 5)

```aidl
void generateStreamingWithOptions(String requestId, String profileId, String modelId, String prompt, String optionsJson, ILlmStreamCallback callback);
```

Like `generateStreaming`, with options for this request as a JSON object or null. `{"thinking": true}` or `false` overrides the owner's setting for the server. Profiles that support it have a boolean `thinking` with that setting in `getProviderProfilesJson()`; the others ignore the option. Unknown options are ignored, too.

### Pictures (API version 6)

```aidl
void generateStreamingWithImage(String requestId, String profileId, String modelId, String prompt, in ParcelFileDescriptor image, String optionsJson, ILlmStreamCallback callback);
```

`generateStreamingWithOptions` with one JPEG, PNG or WebP picture. Use it on profiles with `supportsImage`; others answer `MODEL_CAPABILITY_MISMATCH`. For a server the owner states whether its model understands pictures; for `on-device` the value is always true, although a text-only model fails with `GENERATION_FAILURE`. Limits: 32 MiB on the phone, 8 MiB for servers. Smaller is faster, and models scale pictures down anyway. Close your own descriptor after the call returns.

### Streaming agent answers (API version 3)

```aidl
void generateAgentStreaming(String requestId, String profileId, String prompt, String capabilitiesJson, String publicQuery, ILlmStreamCallback callback);
```

The streaming variant of `generateWithCapabilities` and `generateWithPublicQuery`. `publicQuery` is required with the `web` capability and must be null without it.

An answer from a server that repeats itself or exceeds 100,000 characters is stopped and ends with ` […]`. Reasoning that repeats itself or exceeds 40,000 characters ends with `GENERATION_FAILURE`.

Stable error codes: `INVALID_REQUEST`, `UNKNOWN_PROVIDER`, `UNKNOWN_MODEL`, `PROVIDER_NOT_READY`, `PROVIDER_ACCESS_DENIED`, `NETWORK_FAILURE`, `MODEL_CAPABILITY_MISMATCH`, `GENERATION_FAILURE`, `REQUEST_CANCELLED`, `REQUEST_ALREADY_ACTIVE`, `TOO_MANY_REQUESTS` (at most 16 unfinished requests per app), `NOT_ENOUGH_MEMORY` (the model is larger than the memory of the phone).

## Client manifest

Clients must declare the service permission and package visibility:

```xml
<uses-permission android:name="de.fgna.androidllmservice.permission.BIND_LLM_SERVICE" />

<queries>
    <package android:name="de.fgna.androidllmservice" />
</queries>
```

The permission uses Android's `normal` protection level so independently signed clients can request it. The Binder service requires the permission directly on the service component; no extra approval flow is used.

## Binding example

Bind explicitly to the service package and action:

```kotlin
val intent = Intent("de.fgna.androidllmservice.BIND").apply {
    setPackage("de.fgna.androidllmservice")
}

val bound = context.bindService(
    intent,
    serviceConnection,
    Context.BIND_AUTO_CREATE,
)
```

If the client does not declare `de.fgna.androidllmservice.permission.BIND_LLM_SERVICE`, Android rejects access to the exported service. A client that declares the permission can bind and use local inference. Network profiles additionally require owner approval of that package and its current signing identity.

## Runtime behavior

Clients should expect these states and handle them explicitly:

1. Service package is not installed.
2. Service is installed but cannot be bound, for example because the permission declaration is missing.
3. Service is available but no model is registered.
4. Model is ready and generation can be requested.
5. Runtime initialization or generation fails and the callback returns an error.

A client should never silently fall back to a remote provider because the local service is unavailable. Any remote inference path should be an explicit product decision and user-visible configuration.

## Compatibility rules

The AIDL contract is a public API boundary. Changes should follow these rules:

- Do not reorder existing methods.
- Do not remove existing methods without a migration path.
- Do not change parameter or callback semantics in place.
- Prefer additive methods for new capabilities.
- Keep existing client behavior valid across compatible service updates.
- Treat model/provider metadata additions as optional for older clients.

If a future breaking change is unavoidable, introduce an explicit versioned contract rather than changing the existing interface silently.

## Recommended client UX

When local inference is required, show actionable states rather than generic errors. Useful messages include:

- Android LLM Service is not installed.
- Android LLM Service cannot be accessed; verify the client declares the Binder permission.
- Open Android LLM Service and select a model first.
- Local inference failed; open the service diagnostics for details.

This keeps the dependency understandable without coupling the client UI to service internals.

## Reusable CLI agent profiles

No AIDL methods were added or reordered for Codex, Claude Code or OpenCode. API version
6 remains valid. Discover profiles, select one with `type: "agent"`, and keep its stable
`id`. The optional `engine` field identifies `codex`, `claude` or `opencode`; old/manual
profiles omit it. `modelName` is the configured exact host model/agent ID. Disabled
agents are not listed and direct calls cannot invoke them. Never substitute a different
engine, model or server if a saved selection is missing or fails.

Any independently signed app can request the normal Binder permission. The owner must
also approve its package and complete current signer set in Android LLM Service. Grants
cover all configured network profiles, not local inference or automatic fallback.
Revoked grants and changed signers are denied on subsequent discovery, capability and
generation calls. Shared UIDs are denied. A legacy LocalChat approval migrates only to
its original package/fingerprint, without approving other clients. Existing local
inference and LocalChat's public Binder usage remain compatible.

For owner-visible discovery on Android 11+, a compatible client can advertise an
exported activity with this additional intent filter (it should open its ordinary UI,
never run a prompt automatically):

```xml
<intent-filter>
    <action android:name="de.fgna.androidllmservice.CLIENT" />
    <category android:name="android.intent.category.DEFAULT" />
</intent-filter>
```

This marker provides package visibility only; it confers no permission or approval.
Manual package approval is also available for clients visible to the service. Missing
or incompatible apps are not granted access. The owner sees signer fingerprints and
can revoke each entry, including an uninstalled or changed-signer app.

For these bounded CLI profiles use `getAgentCapabilitiesForProfile(id)` (API >= 4)
then `generateAgentStreaming(requestId, id, assembledPrompt, "[]", null, callback)`
(API >= 3). The capability response optionally includes an `adapter` object with
version, engine, exact model, status, configured authentication and synthetic-only
state. Clients must treat these additions as optional. Keep the synthetic prompt
exactly `Reply with OK.` while the host is synthetic-only. Maximum prompt size is
32 KiB UTF-8. Do not send tool/capability selections, file paths, workspace/repository
paths or sessions; these profiles expose prompt/response only. No provider credentials,
endpoint URL or bearer token belong in a client app.

Adapter v1 refuses live streaming before invocation; the existing transport retries
buffered mode and emits the complete text as one delta. `onSuccess` supplies the exact
selected model and profile ID. Use `cancelRequest(requestId)` for timeout/cancellation;
requests and cancellation remain scoped to the calling UID. A client death also cancels.
Transport authentication, provider login, entitlement, quota, version/isolation and
runtime failures have distinct safe codes; handle unknown codes as failures. No raw
provider diagnostics are returned. The [independent test client](../tools/agent_test_client/README.md)
provides a runnable integration example with a separate signing identity.
