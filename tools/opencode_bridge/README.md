# Experimental OpenCode bridge (#40)

First slice only: loopback HTTP, synthetic prompts, no Android exposure yet.
Requires Python 3.9+, Linux and a locally installed OpenCode CLI. Check
`opencode --version`, `opencode run --help` and `opencode models` first.
The exact JSON event protocol and -- argument handling must be validated on the
installed version. CLI reference: https://opencode.ai/docs/cli/commands.

Run tests: `cd tools/opencode_bridge && python3 -m unittest -v`.

Before a live synthetic smoke test, configure a dedicated unprivileged account
and empty workspace, a fixed Qwen provider pointing only to the owner's server,
and a primary agent named chat-only with all tool permissions denied.
OpenCode configuration differs between versions; verify the installed version's
deny rules, disable plugins/MCP and constrain network egress to the Qwen server.
Do not reuse a developer account, credentials or project workspace. OpenCode
may persist sessions and prompts; use disposable isolated state for synthetic
testing. The bridge does not enforce these OS-level prerequisites itself.

Start only after those prerequisites:
```sh
python3 bridge.py --synthetic-only --model local/qwen --workspace /path/to/empty-workspace
curl http://127.0.0.1:8765/v1/models
curl -H 'Content-Type: application/json' -d '{"model":"local/qwen","messages":[{"role":"user","content":"Reply with OK"}],"stream":false}' http://127.0.0.1:8765/v1/chat/completions
```
Replace local/qwen with the exact installed provider/model ID in both places.

Do not expose the port to LAN or Internet. Authentication/TLS, authorization
at the Android Binder boundary, session retention and actual tool isolation
are required follow-up gates before any real coaching traffic. Parsing tool
events is detection, not prevention. No fallback or automatic model selection.

## Authenticated loopback TLS test

For synthetic testing only, create a private token and a short-lived local test certificate outside the repository. Pass `--token-file /path/to/token --tls-cert /path/to/cert.pem --tls-key /path/to/key.pem` to the bridge. The token must contain at least 32 ASCII non-whitespace characters and the file must have no group/other access. Both endpoints require `Authorization: Bearer <token>` in this mode. Trust the test certificate explicitly using curl --cacert; do not disable certificate validation. The listener remains loopback-only even with TLS. This is not a production deployment configuration. Android credential storage, certificate trust, caller authorization and OS-level tool/egress isolation remain required before LAN exposure.
