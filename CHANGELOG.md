# Changelog

All notable changes to Android LLM Service will be documented here.

The project follows semantic versioning where practical.

## 1.1.0 (unreleased)

### Added

- Several imported models with one active model; clients can list them and request a specific one (#2).
- Several named agents, also on the same server. Profiles tell clients their type and server, and capabilities can be read per agent (Binder API version 4, #59).
- Several named servers, each with its own address, token and certificate. Clients see each offered server as its own profile; the existing LAN and agent settings are kept (#58).
- Imported models can be renamed and removed individually. The list shows size, load state and GPU or CPU, and warns before loading if memory is short (#60).
- A temperature per server; empty leaves it to the server. Thinking can be turned off per server, and apps can choose it for each request (Binder API version 5).
- Streamed answers about pictures, on the phone and with your own server if its model understands them (Binder API version 6).
- Streaming generation over Binder and API version detection (`getApiVersion`). All existing AIDL methods are unchanged.
- Streamed answers from your own server and the agent service, with a fallback for servers without streaming (Binder API version 3).
- Recommended models with size, license and download link; the app itself downloads nothing.
- Signed, reproducible releases through GitHub Actions.
- Optional OpenAI-compatible local HTTP API with streaming, off by default and always token-protected (#3).
- A changed certificate fingerprint keeps the saved token after explicit confirmation; unsaved settings are marked and cannot be tested by mistake (#44).
- Import progress, adaptive launcher icon, store metadata and F-Droid build preparation.

### Fixed

- Model import ran on the main thread and could freeze the app; it now runs in the background and survives rotation.
- A server model that repeats itself endlessly is stopped; the answer ends after the first repetition.
- The loaded model is released after five idle minutes, and requests of terminated clients are cancelled.
- A failed GPU run no longer repeats already streamed text through the CPU fallback.
- A client whose callback fails, or missing storage for an image, no longer crashes the service; image requests end with their client.
- Prompt, answer and running work on the on-device tab survive screen rotation.
- Local HTTP API: slow requests without a token can no longer occupy it for long, generation stops when the client leaves, and deeply nested JSON is refused.
- The connection test shows what the agent service really offers, and the API switch is correct after repeated start failures.
- Files of an interrupted model import are removed at the next start.
- One app can no longer block the service for others: callbacks do not wait for the client, and each app can have at most 16 unfinished requests (`TOO_MANY_REQUESTS`).
- The OpenCode bridge refuses requests from web pages, and the release key is no longer available to build and test code.
- The in-app guide covers several models, your own server, the agent and the HTTP API, and no longer claims that models are not copied.

### Security

- Cleartext traffic is disabled and the unused storage permission is gone.
- Image requests are limited to 32 MiB.

### Changed

- The management UI settings are organized into three top-level tabs: On-device (model and runtime management), Remote (direct LAN model endpoint with model, bearer token, TLS fingerprint and connection test) and Agents (Pydantic AI endpoint, credentials and connection test).
- Agent endpoint capabilities are discovered by the connection test and shown with explicit undiscovered and failure states; unsaved endpoint drafts are kept per provider while switching tabs and bearer tokens stay in memory only.
- Saved network settings, the LocalChat network grant and the Binder/AIDL contract are unchanged. Capability activation per conversation remains in LocalChat.

## 1.0.0

First public stable release.

- Shared on-device LiteRT-LM runtime exposed through Binder/AIDL.
- Persistent registration of an existing `.litertlm` model without duplicating the model into app-private storage.
- GPU-first inference with CPU fallback.
- Text generation and image-assisted generation through the shared service contract.
- Permission-based access for independently signed client apps via `de.fgna.androidllmservice.permission.BIND_LLM_SERVICE`.
- PocketDev-style management and test UI with model selection, diagnostics and direct prompt execution.
- German UI with English fallback based on system language.
- Public documentation, security guidance, contribution files, repository templates and release instructions.
- Dedicated launcher icon and real English UI screenshot in the public documentation.

### Known limitations

- One active on-device model at a time.
- No Binder cancellation API yet.
- No LAN or remote-provider backend in the baseline release.
- Binder/AIDL compatibility should be treated as stable for existing clients; future changes should be additive where possible.
