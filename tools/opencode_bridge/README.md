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


## Linux installation checklist (required isolation)

The following is a staged installation procedure, not a production-ready deployment.
The dedicated account is mandatory; never run the bridge as your normal development
user. A successful response or denied tool event alone does not demonstrate isolation.

### 1. Create a dedicated service identity

Run on the Linux host:

```sh
if ! id llmbridge >/dev/null 2>&1; then
    sudo useradd --system --create-home --home-dir /var/lib/llmbridge \
      --shell /usr/sbin/nologin llmbridge
fi
sudo chmod 700 /var/lib/llmbridge
sudo install -d -m 700 -o llmbridge -g llmbridge \
  /var/lib/llmbridge/workspace /var/lib/llmbridge/.config/opencode
id llmbridge
sudo -u llmbridge ls -la /var/lib/llmbridge/workspace
```

Check that the account cannot traverse or read developer projects, credentials,
SSH keys or other private files. For example, from the developer account:

```sh
sudo -u llmbridge test -x "$HOME/Projects" && echo "REVIEW: project traversal possible"
sudo -u llmbridge test -r "$HOME/.secrets" && echo "REVIEW: secrets directory readable"
```

These checks are preliminary only; verify access to actual protected files
without printing their contents. Do not change unrelated directory permissions
blindly. Enforce filesystem isolation in the service sandbox before deployment.

### 2. Provision only required runtime files

Install a trusted, version-verified OpenCode binary outside the developer home.
Give llmbridge its own HOME, XDG config/data/cache/state, empty workspace and
fixed chat-only configuration. Deny tools, disable plugins/MCP and prohibit
external provider fallback. Copy only the dedicated Qwen credential using
restricted file permissions; never copy the developer's general config or
credential store. Restrict outbound connections to the intended Qwen endpoint.
Verify these restrictions with positive and negative tests.

### 3. Prepare authenticated TLS

Choose a free loopback port (check with ss -ltn); do not replace existing
listeners. Create a separate random bearer token and a private TLS key outside
the repository, with restrictive permissions. For a private certificate use
a subjectAltName matching the intended server IP or DNS name, and verify its
SHA-256 certificate fingerprint over a trusted channel:

```sh
openssl x509 -in server.crt -noout -fingerprint -sha256
```

Do not regenerate an existing trusted certificate or token unintentionally.
Provision only the necessary files to the service account. Never commit or
paste private keys or tokens into issue comments. Test HTTPS on loopback with
explicit certificate trust, a 401 without credentials, and a synthetic prompt
with valid credentials. Never use curl -k.

### 4. Android and network acceptance (pending)

The companion Android security implementation is tracked in PR #42.
Configure the HTTPS endpoint, exact model ID, bearer token and, for a private
certificate, the verified SHA-256 leaf fingerprint in Android LLM Service.
Explicitly grant LocalChat network access there. Clients must not configure
the endpoint themselves. Verify wrong token, wrong certificate, wrong hostname,
revoked client grant, and successful synthetic chat before real data.

Do not expose the bridge through a reverse proxy or LAN listener until the
dedicated runtime, filesystem and egress isolation, retention policy, TLS and
client authorization gates are validated and the owner approves deployment.
No router port forwarding. A previous loopback TLS smoke test succeeded but
the reply unexpectedly mentioned the developer repository; context isolation
is therefore still unverified. Keep real conversation data out of this setup.
