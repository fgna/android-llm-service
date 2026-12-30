# Agent adapter v1 — private prompt/response service

Codex, Claude Code and OpenCode share the existing authenticated HTTPS
`/v1/models` and `/v1/chat/completions` adapter seam. Android uses the existing
named server/agent catalog and Binder API; neither this bridge nor authorization
depends on LocalChat. The older `tools/opencode_bridge` remains experimental.
This bridge reuses its TLS and bearer comparison helpers; it replaces the
operator-supplied workspace, unbounded capture and external isolation assumptions.

## Setup from the Agents tab

Choose **Set up agent**, engine and existing server, or add a new hidden server.
Copy the versioned setup command and run it from a reviewed source checkout on
the Linux host. It generates private reviewable files and a complete README;
it does not install software, copy credentials, start a service or create a
public listener. Read that README in the generated directory, complete the
provider's supported host login if necessary, and provision a dedicated account.

For example, generation alone (no account or provider call):

```sh
python3 tools/agent_bridge/setup.py --adapter-version 1 --engine codex --output /tmp/llm-agent-setup-codex
```

Python 3.9+, bubblewrap with unprivileged user namespaces, systemd, CA certificates
and a pinned CLI installed under `/opt/agent-cli` are required. On Debian/Ubuntu,
the owner can install OS prerequisites with `sudo apt-get install python3 bubblewrap
ca-certificates nodejs npm`. Use the selected CLI's supported installer and exact
version; npm installations, if supported for the host architecture, can use
`sudo npm install -g --prefix /opt/agent-cli @openai/codex@0.162.1`,
`@anthropic-ai/claude-code@2.1.358`, or `opencode-ai@1.19.6`, respectively.
The resulting entry point is under `/opt/agent-cli/bin`; configure `executable`
to that path. The whole runtime must be in `/usr` or `/opt/agent-cli`, with no
symlinks into developer directories. Never install or log in as the developer
account for this service. Do not copy developer config, MCP, plugins or sessions.

The generated `provider_hosts` allowlist contains exact TLS authorities
(`api.openai.com:443`, `api.anthropic.com:443`, or the explicit supported provider).
Use only hosts required by the selected provider. Additional providers and
custom OpenCode provider configurations need separate version-specific validation;
there is no automatic fallback. The adapter passes the configured exact model
and fixed chat-only agent, with no resume/continue flags.

**Keep `isolation_verified=false` until the offline probe succeeds under the
reviewed unprivileged service unit.** Temporarily use
`ExecStart=/usr/bin/python3 -m tools.agent_bridge.probe` and
`StandardOutput=journal` in that unit, then run it explicitly as owner and examine
the exit status. It uses only an empty credential fixture, a private sentinel,
a local socket and denied proxy requests; it never invokes a CLI or provider.
Restore the reviewed bridge ExecStart afterward. The probe checks filesystem,
host-loopback denial, denied CONNECT and disposable state. Also validate process
cancellation under that host's kernel/systemd policy before accepting real data.
Failure is a resumable checkpoint, never a reason to bypass sandbox options.

The unit omits `ProtectKernelTunables=yes` because its locked `/proc` submounts
prevent bubblewrap's unprivileged user/PID namespace from mounting fresh procfs.
The service retains `NoNewPrivileges=yes`, `ProtectSystem=strict` and
`ProtectHome=yes`, and bubblewrap drops all capabilities.

The CLI runs in a mount/PID/user/network namespace with fresh HOME/XDG directories,
empty `/work`, dropped capabilities, no developer filesystem and only its own
supported credentials. Host files, service tokens and other engine credentials
are absent. A per-request Unix-socket CONNECT relay permits only owner-selected
provider authorities; direct host/LAN access is unavailable in the network
namespace. The inner proxy is private to that namespace. CLIs must support the
proxy environment for the pinned version; a failed proxy connection has no
unrestricted-network fallback. OS unit resource limits cap memory, CPU and tasks.

Only supported credential keys are provisioned in the mode-600 host credential
file (see generated README). Codex can use dedicated API authentication or its
supported login credential object; Claude can use a dedicated API key or a
supported setup-token OAuth token; OpenCode can use supported built-in provider
keys or its dedicated auth object. A local auth-status command is run during host
inspection. **Configured authentication is not proof of API entitlement, account
validity or remaining quota.** Only an explicitly authorized synthetic invocation
can test that. No subscription/API entitlement is assumed.

Configure the server URL, bearer token and verified TLS fingerprint in the wizard;
this reuses Android Keystore storage and the certificate-change confirmation.
**Save connection** sends no prompt. **Check host / retry** discovers engine,
CLI version, adapter version, configured authentication and isolation status.
**Authorize and run synthetic prompt** sends only `Reply with OK.` and shows the
selected engine, returned model and answer. Then review a unique profile name
and individual client signer fingerprints. Saving enables the profile and grants
those selected identities access to owner-configured network profiles. Back,
Cancel and retry create no enabled agent. A paused checkpoint saves choices only;
server credentials remain in the existing secure server store. A newly added
server stays hidden, including when setup is canceled. Existing servers are reused.

The bridge defaults to **127.0.0.1**, always with TLS and bearer authentication.
For a fresh Linux host the owner may explicitly edit `listen` to that host's
RFC1918 private IPv4 address, provision a matching certificate SAN, and restrict
its firewall to the private test network before separately authorizing service
startup. Public, wildcard and non-private bind addresses are rejected. No router
port forwarding or public ingress. An existing separately approved private HTTPS
gateway can instead reach the default loopback listener. The generated script
installs/starts no listener or gateway and performs no deployment. Keep `synthetic_only=true` until the owner separately
authorizes real data after isolation and provider behavior have been verified.

## Adapter contract

`GET /v1/models`, bearer authenticated, returns entries such as:

```json
{"data":[{"id":"exact-model-id","engine":"codex","model":"exact-model-id","cli_version":"0.162.1","adapter_version":1,"status":"ready","authentication":"configured_unverified","entitlement":"not_checked","capabilities":[],"max_enabled_capabilities":0,"streaming":false,"synthetic_only":true}]}
```

`ready` means the pinned installed CLI, configured auth and isolation gate passed;
it does not claim successful provider usage. Missing engines/models, unsupported
versions, required provider login and unverified isolation are explicit statuses.

The existing chat endpoint additionally requires `engine` for these CLI profiles:

```json
{"engine":"codex","model":"exact-model-id","messages":[{"role":"user","content":"Reply with OK."}],"capabilities":[],"stream":false}
```

There is one assembled prompt (32 KiB maximum), no client session, workspace,
repository, shell command, file, tool, attachment, capability or public-query
control. Unknown fields and nonempty capabilities are rejected. Prompt text goes
over stdin with argv constructed as an array, never shell interpolation.
Codex uses `exec --json --ephemeral`, Claude uses `--print --output-format json
--tools '' --no-session-persistence`, OpenCode uses `run --pure --format json
--agent chat-only` with all permissions denied. Codex loads no user/project config,
MCP or skills; shell, unified execution, multi-agent and web search are disabled.
Tool events and malformed/no-text outputs fail closed, rather than becoming answers.

Results identify `engine`, exact selected `model`, `cli_version` and the existing
`choices[0].message.content`. No CLI stderr or provider error body is returned or
logged. Structured failures distinguish `TRANSPORT_AUTH_REQUIRED`, `AUTH_REQUIRED`,
`ENTITLEMENT_REQUIRED`, `QUOTA_EXCEEDED`, `ENGINE_UNAVAILABLE`,
`VERSION_UNSUPPORTED`, `ISOLATION_REQUIRED`, `RUNTIME_FAILURE`, `OUTPUT_LIMIT`,
`TIMEOUT`, `BUSY` and `SYNTHETIC_ONLY`. Failure classification is conservative:
unknown provider errors remain runtime failures, never claims about entitlement.

There is one active generation or inspection, no queue or second scheduler.
Timeout is 90 seconds; combined stdout/stderr is capped at 256 KiB. Socket closure
cancels the process group; bubblewrap's PID namespace and parent-death handling
kill descendants. Temporary state is removed on success, failure and cancellation.
Android also bounds response reads. CLI live streaming is not enabled in adapter
v1: a streamed request is refused with 422 **before invocation**, then the existing
Android transport retries once in buffered mode and emits the complete result as
one Binder delta. This avoids duplicate provider calls.

## Verification evidence and remaining gates

Offline tests run without a device, provider account or CLI invocation:

```sh
python3 -m unittest tests.test_agent_bridge
./gradlew :app:testDebugUnitTest --tests '*AgentSetup*Test' --tests '*AgentProfilesTest' --tests '*NetworkClientGrantTest' --tests '*LanResponseBoundsTest'
```

Recorded locally on 2026-12-29: 66 focused Android unit/Compose tests and 30
Python adapter/settings tests passed, with no skipped Android tests. Service and
independent-client debug APKs built; their exported signing certificates differ.
The full repository suite was not run. The auxiliary legacy TLS check was blocked
by the execution sandbox, rather than treated as a compatibility pass.

CLI evidence:

| Engine | Installed CLI | Local verification | Genuine response |
| --- | --- | --- | --- |
| Codex | 0.162.1 | `--version`, `exec --help`, isolated-config feature names | Not run |
| Claude Code | 2.1.358 | `--version`, `--help` | Not run |
| OpenCode | 1.19.6 | `--version`, `run --help` | Not run |

Documented interfaces: [Codex noninteractive mode](https://developers.openai.com/codex/noninteractive),
[Claude CLI reference](https://code.claude.com/docs/en/cli-reference),
[OpenCode CLI](https://opencode.ai/docs/cli/). Current OpenCode documentation also
contains V2 behavior; this adapter is pinned to installed V1 1.19.6, uses its
version-checked flags and V1 permission configuration, and rejects other versions.

The execution environment denies AF_UNIX and NETLINK_ROUTE sockets; an auxiliary
legacy bridge TLS test was also blocked by its private-network policy; the actual
bubblewrap/proxy probe therefore fails. This is recorded as **isolation unverified**.
The proxy handler is tested over TCP with real denied requests, but its Unix socket
and namespace integration have not been verified here. Mocked protocol fixtures
prove no compatibility with a genuine provider. No credentials were reused,
provider prompt issued, paid call made, host installed/deployed or device used.
All three genuine CLI/model responses, proxy compatibility, OS isolation and
independently signed on-device Binder invocation remain live acceptance gates.
Record exact CLI/model, returned text, safe error codes, cancellation/denial results
and host isolation evidence after separate owner authorization; never record
credentials or real private prompts. Until then this is a synthetic-only MVP
implementation, not a claim that the issue's live acceptance criteria are met.
