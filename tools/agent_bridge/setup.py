"""Generate adapter-v1 host setup files for explicit owner review. Never installs or starts services."""
import argparse
import json
from pathlib import Path

VERSIONS = {"codex": "0.162.1", "claude": "2.1.358", "opencode": "1.19.6"}


def generate(engine, output):
    output = Path(output)
    output.mkdir(mode=0o700, parents=True, exist_ok=False)
    config = {"adapter_version": 1, "listen": "127.0.0.1", "isolation_verified": False, "synthetic_only": True,
              "credentials": "/var/lib/llmagent/credentials.json", "token_file": "/var/lib/llmagent/token",
              "tls_cert": "/var/lib/llmagent/server.crt", "tls_key": "/var/lib/llmagent/server.key", "port": 8765,
              "provider_hosts": ["REPLACE_WITH_PROVIDER_HOST:443"],
              "profiles": [{"engine": engine, "model": "REPLACE_WITH_EXACT_MODEL_ID", "version": VERSIONS[engine],
                            "executable": "/opt/agent-cli/bin/" + engine}]}
    (output / "config.json").write_text(json.dumps(config, indent=2) + "\n")
    (output / "config.json").chmod(0o600)
    (output / "llm-agent-bridge.service").write_text('''[Unit]
Description=Android LLM Service agent adapter v1 (private synthetic validation)
After=network-online.target
[Service]
User=llmagent
Group=llmagent
WorkingDirectory=/opt/llm-agent-bridge
ExecStart=/usr/bin/python3 -m tools.agent_bridge.server --config /var/lib/llmagent/config.json
Environment=AGENT_BRIDGE_UNIT=1
# Leave /proc free of locked submounts so unprivileged bwrap can mount fresh procfs.
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
PrivateDevices=yes
ProtectKernelModules=yes
ProtectControlGroups=yes
RestrictSUIDSGID=yes
LockPersonality=yes
RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK
ReadWritePaths=/var/lib/llmagent
UMask=0077
TasksMax=64
MemoryMax=1G
CPUQuota=100%
RuntimeMaxSec=1h
StandardOutput=null
StandardError=null
[Install]
WantedBy=multi-user.target
''')
    package = {"codex": "@openai/codex", "claude": "@anthropic-ai/claude-code", "opencode": "opencode-ai"}[engine]
    (output / "README.txt").write_text(f'''Agent adapter v1: {engine} {VERSIONS[engine]}
Generated locally. Nothing was installed or started. Re-running with the same output directory
refuses to overwrite it. Review these files before taking the following explicit host actions.

1. On a Linux host with systemd, install Python 3.9+, bubblewrap, CA certificates and the exact
   CLI {VERSIONS[engine]} using its supported official installer. For Debian/Ubuntu and a supported
   npm host architecture, review and explicitly run:
   sudo apt-get install python3 bubblewrap ca-certificates nodejs npm
   sudo npm install -g --prefix /opt/agent-cli {package}@{VERSIONS[engine]}
   The generated executable is /opt/agent-cli/bin/{engine}. You may instead install an official native
   build and set executable to its exact path under /opt/agent-cli. Never auto-upgrade this runtime.
   Use that fixed entry point, with
   all required runtime files under /opt/agent-cli or /usr, never symlinks into a developer home.
   Official CLI docs:
   Codex: https://developers.openai.com/codex/cli/
   Claude: https://code.claude.com/docs/en/setup
   OpenCode: https://opencode.ai/docs/
   User namespaces must work under the unprivileged service account. Failures are a checkpoint,
   not a reason to remove sandbox flags. CLIs other than these exact versions are refused.
2. Create the dedicated account and directories yourself, after reviewing existing host state:
   sudo useradd --system --create-home --home-dir /var/lib/llmagent --shell /usr/sbin/nologin llmagent
   sudo chmod 700 /var/lib/llmagent
   Install this reviewed repository under /opt/llm-agent-bridge, owned by root, not writable by llmagent.
   Install the reviewed config in /var/lib/llmagent/config.json (llmagent owner, mode 600).
   Do not reuse a developer workspace, HOME, MCP, plugins, credentials or session store.
3. Set the exact provider model ID (provider/model for OpenCode) in config.json. The Android agent
   ID is this same ID. Set provider_hosts to the exact provider HTTPS authority, e.g. api.openai.com:443
   or api.anthropic.com:443. No wildcards. Auth servers may also be required. The per-request
   network namespace has no host/LAN connectivity; the CONNECT relay permits only these authorities.
   Provider certificates remain verified by the CLI. Configure only supported provider auth.
4. Provision a separate /var/lib/llmagent/credentials.json, mode 600 and owned by llmagent.
   Supported keys: OPENAI_API_KEY for Codex; ANTHROPIC_API_KEY or CLAUDE_CODE_OAUTH_TOKEN for Claude;
   OPENAI_API_KEY/ANTHROPIC_API_KEY or opencode_auth for OpenCode. A Codex login auth.json object can
   be provisioned as codex_auth. No keys are generated, copied or printed by this setup script.
   If provider login is interactive, complete codex login, claude auth login / claude setup-token,
   or opencode auth login on the host using a NEW dedicated account and dedicated state. Provision
   only that account's supported credential material; do not copy your developer account's files.
   Check provider terms, API entitlement, billing and quota. Subscription access is not assumed.
5. Create a separate random service bearer token (at least 32 printable ASCII characters) in the
   token file, mode 600. Provision TLS key/cert at the configured paths with the same permissions.
   Certificate SAN must match the private gateway hostname used by Android. Verify its SHA-256
   fingerprint over a trusted channel: openssl x509 -in server.crt -noout -fingerprint -sha256
   Never put a secret in a shell argument, generated command, log, diagnostic report or source control.
6. Review/install the systemd unit yourself; no enable/start command is generated or executed here.
   ProtectKernelTunables is intentionally omitted: its locked /proc submounts would prevent
   unprivileged bwrap from mounting fresh procfs in the user/PID namespace. The unit retains
   NoNewPrivileges, ProtectSystem and ProtectHome; bwrap still drops all capabilities.
   Before a provider call, validate isolation under that exact unit: process uid is unprivileged;
   bwrap mount namespace cannot read a private sentinel outside /usr, /opt/agent-cli and request state;
   direct network access fails, CONNECT to an unlisted authority fails; request state disappears;
   process-group cancellation kills children. To run the included OFFLINE probe (no CLI/provider call),
   temporarily set ExecStart=/usr/bin/python3 -m tools.agent_bridge.probe and StandardOutput=journal
   in the reviewed unit, run it explicitly as owner, and inspect its exit status / ISOLATION_PASS result.
   Restore the original reviewed bridge ExecStart afterward. The probe uses no real credentials.
   Only after these checks set isolation_verified=true. Keep synthetic_only=true.
7. Default listen is 127.0.0.1. For a fresh host without a private HTTPS gateway, explicitly edit
   listen to that host's RFC1918 private IPv4 address (10/8, 172.16/12 or 192.168/16); public and
   wildcard binds are rejected. Set a matching certificate SAN and a firewall rule permitting only
   the owner's private test network. Do not configure router port forwarding or public ingress.
   Alternatively retain loopback and reuse an existing separately owner-approved private HTTPS gateway.
   Only on separate authorization start the reviewed unit for private synthetic validation. Nothing
   in this script starts it. HTTPS and a bearer token are mandatory in both modes. On Android choose server, HTTPS URL, token and verified pin.
   'Check host' checks installed version and configured auth without a paid request. Then explicitly
   authorize 'Reply with OK.' and record CLI/model/result. Approve each test client's signing identity.
8. Genuine response, provider authentication, entitlement, proxy support and device Binder behavior
   remain unverified until the authorized live test succeeds. Record exact versions and negative probes.
   Keep synthetic_only=true until isolation and all provider-specific behavior are verified and the
   owner separately authorizes real prompts. This script never switches that setting for you.
''')
    return output


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adapter-version", type=int, choices=[1], required=True)
    parser.add_argument("--engine", choices=VERSIONS, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    try:
        generate(args.engine, args.output)
    except FileExistsError:
        raise SystemExit("Checkpoint already exists. Review the existing files or choose a new output directory.") from None
    print("Setup files generated for review. Read README.txt in the selected output directory; nothing was installed or started.")
