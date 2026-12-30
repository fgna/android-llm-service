# Android LLM Service

An independently installable Android inference service that provides a shared on-device LLM runtime to multiple apps through Binder/AIDL and an optional token-protected local HTTP API.

Android LLM Service manages models and inference centrally. It can be installed, configured and tested on its own; no chat app is required. Compatible apps such as TaskOS, Personal Library and LocalChat are independent clients of the same service. Client apps can submit text or image-assisted prompts without embedding their own LiteRT-LM runtime or maintaining another multi-gigabyte model copy.

The baseline is intentionally focused: imported `.litertlm` models, local inference on the phone, a Binder/AIDL API, diagnostics, permission-based client access, and a small management UI. The optional LAN text provider uses authenticated HTTPS; external API providers are not required for the on-device baseline.

## Screenshot

![Android LLM Service management UI](fastlane/metadata/android/en-US/images/phoneScreenshots/1.png)

## What it does

- Imports one or more `.litertlm` models through Android's Storage Access Framework into a single service-owned copy. The import needs free space for the full model; the original file can be deleted afterwards.
- Runs local inference through LiteRT-LM, preferring GPU and falling back to CPU when needed.
- Exposes text generation over Binder/AIDL, optionally streamed, and lets clients list and select imported models.
- Optionally offers an OpenAI-compatible [local HTTP API](docs/LOCAL_HTTP_API.md) (off by default, always token-protected).
- Unloads the model after five idle minutes to free memory.
- Exposes image-assisted generation over Binder/AIDL using a `ParcelFileDescriptor`, on the phone and with servers whose model understands pictures.
- Lets multiple independently signed client apps share the same service-owned runtime and model registration.
- Uses an explicit Android permission as the client opt-in and access boundary.
- Provides a tabbed management UI: Local models (models, a question to try them and the local HTTP API), Servers & agents (named connections with their model offering and hosted manual, Codex, Claude Code and OpenCode profiles grouped underneath), and App access (installed client names and icons, explicit network approval and revocation, with package names and signing fingerprints in expandable details). Connections keep their address, token, TLS fingerprint, optional temperature, switches for thinking and pictures, and connection test. Agent profiles keep their server, engine, model, enablement and guided setup; client approval is managed separately in App access. Endpoint capabilities are discovered by the connection test and shown with explicit undiscovered and failure states; unsaved endpoint drafts are kept while switching tabs. Capability activation per conversation stays in the client app. CLI profiles default to bounded synthetic-only prompt/response operation; see the [host setup and verification status](tools/agent_bridge/README.md). Network profiles require separate per-client authorization (see Client access below).

## Architecture

```text
TaskOS     Personal Library     LocalChat     Other compatible apps
   │              │                │                 │
   └──────────────┴────────────────┴─────────────────┘
                          │ Binder / AIDL + permission
                          ▼
                  Android LLM Service
                          │ LiteRT-LM
                          ▼
                  Registered .litertlm model
```

Clients keep their own user interface, workflows and data while delegating inference to the service. They do not need to install LocalChat, embed the runtime, or store another model copy. Other local programs can optionally use the token-protected HTTP API.

## Requirements

- Android 8.0 / API 26 or newer
- JDK 17 for local builds
- Android SDK Platform 37.1
- A compatible `.litertlm` model already present on the Android device

Current LiteRT-LM dependency:

```text
com.google.ai.edge.litertlm:litertlm-android:0.20.0
```

## Build

The repository includes the Gradle wrapper, pinned by checksum, so a system-wide Gradle installation is not required.

```bash
chmod +x gradlew
./gradlew test
./gradlew assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install or update it with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## First run

1. Open **Android LLM Service**.
2. Import a `.litertlm` model that is already stored on the phone. The app recommends some and opens their download in the browser.
3. Run diagnostics if you want to verify model access and runtime initialization.
4. Send a prompt from the built-in test UI.
5. Client apps that declare the Binder permission can use the service directly; no manual approval step is required.

Clients never need their own model copy.

## Client integration

The exported Binder service uses:

```text
Package:    de.fgna.androidllmservice
Action:     de.fgna.androidllmservice.BIND
Permission: de.fgna.androidllmservice.permission.BIND_LLM_SERVICE
```

The AIDL contract lives under:

```text
app/src/main/aidl/de/fgna/androidllmservice/
```

The current interface supports:

- checking whether a model is ready
- reading the active model name and listing all imported models
- text generation, complete or streamed
- cancelling a request
- image-assisted generation

See [`docs/CLIENT_INTEGRATION.md`](docs/CLIENT_INTEGRATION.md) for the binding contract and compatibility rules.

### Client access

Client apps declare `de.fgna.androidllmservice.permission.BIND_LLM_SERVICE` in their manifest. The permission uses Android's `normal` protection level so independently signed apps can request it. The exported Binder service itself requires that permission, so apps that do not declare it cannot bind.

The normal Binder permission allows on-device inference for compatible clients independently of LocalChat. The optional local HTTP API has its own token. Network inference requires an explicit owner grant to each installed client package and its current signing identity. Network configuration belongs to Android LLM Service, not client apps.

## API compatibility

The Binder/AIDL contract is treated as a public interface once clients depend on it. Existing methods should not be removed, reordered or have their semantics changed without an explicit compatibility plan. New capabilities should preferably be additive.

Client apps should treat service availability as optional at runtime and show a clear user-facing message when the service is not installed, not compatible or has no model registered.

## Security and privacy

On-device inference processes prompts and images on the phone. The optional server profiles transmit prompt context, including pictures a client attaches, to the selected HTTPS server; there is no automatic remote fallback.

The Binder endpoint is exported because other apps need to bind to it. Access is protected by the custom Android permission required directly on the service component. See [`SECURITY.md`](SECURITY.md) for the trust boundary and reporting guidance.

## Project status

The on-device Binder service is the completed baseline version:

- local import of several models, one active: complete
- local text inference: complete
- image-assisted Binder requests: complete
- shared Binder/AIDL service: complete
- permission-based independently signed client access: complete
- management/test UI: complete

The network profiles (LAN, Pydantic AI agent) are optional and remain subject to the security notes in their guides.

## Optional LAN gateway installation

See [Direct LAN inference with llama.cpp and Nginx](docs/LAN_GATEWAY_INSTALLATION.md) for the tested Qwen setup, Android configuration, troubleshooting and remaining security gates (#43). OpenCode is a separate experimental extension (#40).

## Experimental OpenCode server setup

See the [OpenCode bridge installation and security checklist](tools/opencode_bridge/README.md) for the experimental network provider. A dedicated Linux service account, isolated runtime, authenticated TLS and explicit Android client authorization are required before LAN exposure. This setup is still under validation (#40); the on-device baseline requires no server.

## Maintenance and releases

See [`CONTRIBUTING.md`](CONTRIBUTING.md) for contribution guidance, [`CHANGELOG.md`](CHANGELOG.md) for notable changes, and [`docs/RELEASING.md`](docs/RELEASING.md) for the release process.

## License

Licensed under the Apache License 2.0. See [`LICENSE`](LICENSE).
