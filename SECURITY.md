# Security

Android LLM Service exposes an Android Binder service so other apps can request local inference. Because prompts and images can contain private data and inference consumes significant device resources, access to that endpoint is part of the security boundary.

## Client trust model

The Binder service is exported so separately installed apps can bind to it. Access is controlled by the custom Android permission:

```text
de.fgna.androidllmservice.permission.BIND_LLM_SERVICE
```

The permission uses `protectionLevel="normal"` so independently signed client apps can request it. The exported Binder service declares that permission directly via `android:permission`, therefore apps that do not request the permission cannot bind to the service.

For on-device inference, declaring the permission remains sufficient. Network discovery and invocation additionally require an explicit owner grant for the installed package and its complete current signing-certificate set. The normal permission is retained; a network grant never bypasses it.

This is intentionally a lower-friction trust model for a user-controlled local app ecosystem. It prevents accidental access from apps that do not declare the permission, but it is not intended to defend against a deliberately malicious app that chooses to request the same normal permission.

## Data handling

The on-device profile runs inference through LiteRT-LM and never sends prompts, images or model data anywhere. There is no telemetry.

The server and agent profiles send prompt context to the HTTPS server the owner configured. Address, token and certificate of each server are stored separately, and a request stays on the server it was started with. They need an explicit grant for each installed client package and its current signing identity and are never used as an automatic fallback. Bearer tokens are encrypted with the Android Keystore and excluded from backups.

Models are copied into app-private storage that is excluded from backups.

## Local HTTP API

The API is off by default and listens on `127.0.0.1`. Every request needs the generated bearer token, including on loopback: any app with the `INTERNET` permission can reach loopback, so an open port would bypass the Binder permission. Responses carry no CORS headers. Network profiles are not reachable through this API.

LAN exposure is a separate opt-in and uses unencrypted HTTP. Others on the same network can read prompts and the token.

## Reporting a vulnerability

Please open a GitHub issue for ordinary bugs. For a security-sensitive report that would expose a practical exploit or private information, avoid publishing exploit details until a private reporting channel is available; contact the repository owner directly through an available GitHub contact method.

When reporting, include the Android version, service version/commit, client package, signing/distribution context and the minimum steps needed to reproduce the problem.

## Reusable server agents (adapter v1)

The Agents setup flow supports Codex, Claude Code and OpenCode through the same HTTPS
adapter and Binder boundary. Engine/model selection is explicit; there is no provider
fallback. Owner grants are global to configured network profiles, and the review screen
states that scope. Shared UIDs are refused. Signer rotation or reinstall with a changed
signer requires a new approval; historical signing certificates do not inherit access.
The old LocalChat signer grant migrates only to that same package/fingerprint. Revoking
it removes the legacy key as well, so migration cannot restore a revoked grant.

Credentials remain in Keystore-backed Android endpoint storage or dedicated host state;
clients receive profile metadata and bounded answers only. A host setup checkpoint never
stores a token, provider credential or response. New setup servers are hidden and new
agent profiles stay disabled until final review. Cancellation may retain a hidden server
and its securely saved connection for reuse, but never enables a partial agent.

The host defaults to synthetic-only operation, requires an unprivileged reviewed service
unit and explicit isolation verification, and defaults to authenticated TLS on loopback. Only an explicit owner edit can select
a numeric RFC1918 private IPv4 interface; public and wildcard binds are rejected.
Disposable namespaces and an exact-authority CONNECT relay isolate host files, network
access and request state. Version checks, fixed argv/stdin, denied tools, bounded output,
timeouts and process-group cancellation constrain each invocation. Provider authentication
and quota errors are redacted; no raw provider body, stderr or secret appears in reports.
See [adapter setup, security review and evidence](tools/agent_bridge/README.md). Live
namespace/proxy enforcement and genuine provider responses remain unverified in this
execution environment; keep real data out until those gates have been independently met.
