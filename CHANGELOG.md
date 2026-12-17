# Changelog

All notable changes to Android LLM Service will be documented here.

The project follows semantic versioning where practical.

## Unreleased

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
