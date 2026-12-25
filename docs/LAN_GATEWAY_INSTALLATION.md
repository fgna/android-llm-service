# Direct LAN inference with llama.cpp and Nginx

Status: functional device MVP verified in #43. Security acceptance remains open.
This guide describes the direct backend path; OpenCode is not required.

## Architecture and prerequisites

LocalChat -> Android LLM Service -> HTTPS Nginx gateway -> llama.cpp OpenAI-compatible API.
Use a trusted private network, a Linux gateway with Nginx, Python 3 and OpenSSL,
and an already configured llama.cpp server requiring an API key. Do not expose
either service publicly or configure router port forwarding. Verify firewall
rules and restrict backend access to the gateway. The example uses these
replaceable values:

- Gateway IP: 192.168.1.121; HTTPS port: 9443
- Allowed clients: 192.168.1.0/24
- Backend: 192.168.1.142:9090
- Model: qwen4-35b-a3b-mtp

The gateway-to-backend hop uses HTTP in this verified setup. It exposes prompts
and the backend credential to interception on that network segment. Use only
synthetic test data until this risk is resolved. No production security approval
is implied.

## 1. Prepare credentials and certificate

Store the existing backend API key as a single line in ~/.secrets/qwen-key
with mode 600. Never paste secrets into issue comments or commit them.
Run as the gateway administrator (replace addresses as needed):

```bash
umask 077
mkdir -p ~/.secrets/opencode-tls
chmod 700 ~/.secrets ~/.secrets/opencode-tls
test -s ~/.secrets/qwen-key
if [ ! -s ~/.secrets/opencode-bridge-token ]; then
    openssl rand -hex 32 > ~/.secrets/opencode-bridge-token
fi
# Only create a certificate if neither file exists; do not overwrite trusted keys.
if [ ! -e ~/.secrets/opencode-tls/server.key ] && [ ! -e ~/.secrets/opencode-tls/server.crt ]; then
    openssl req -x509 -newkey rsa:3072 -sha256 -days 365 -nodes \
      -keyout ~/.secrets/opencode-tls/server.key \
      -out ~/.secrets/opencode-tls/server.crt \
      -subj "/CN=192.168.1.121" -addext "subjectAltName=IP:192.168.1.121"
fi
openssl x509 -in ~/.secrets/opencode-tls/server.crt -noout -fingerprint -sha256
ss -ltn | grep ':9443 ' || true
```

The historical filenames are retained for compatibility with the tested setup.
The bridge token is independent of the upstream key. Check that the selected
port is unused before initial deployment. Record the certificate fingerprint
through a trusted channel, not from an unverified network response.

## 2. Verify backend

```bash
curl -fsS --max-time 10 \
  -H @<(printf 'Authorization: Bearer %s\n' "$(cat ~/.secrets/qwen-key)") \
  http://192.168.1.142:9090/v1/models
```

Use the exact model ID from data[].id.

## 3. Create gateway configuration

The following example recreates the device-tested gateway. Adjust both IP
addresses and subnet for your installation. It refuses to overwrite an existing
config. Nginx must include /etc/nginx/conf.d/*.conf. The root-owned configuration
contains credentials; keep it private and do not share nginx -T output. Check
that existing listeners and services will not be disrupted.

```bash
sudo -v
sudo python3 - "$HOME" <<'PY'
import os, pathlib, re, sys
secrets = pathlib.Path(sys.argv[1]) / ".secrets"
token = (secrets / "opencode-bridge-token").read_text().strip()
key = (secrets / "qwen-key").read_text().strip()
for value in (token, key):
    if not re.fullmatch(r"[A-Za-z0-9._~+/-]+={0,2}", value):
        raise SystemExit("Unsupported token format")
os.umask(0o077)
config = f'''
server {{
    listen 192.168.1.121:9443 ssl;
    server_name 192.168.1.121;
    ssl_certificate {secrets}/opencode-tls/server.crt;
    ssl_certificate_key {secrets}/opencode-tls/server.key;
    ssl_protocols TLSv1.2 TLSv1.3;
    access_log off;
    client_max_body_size 256k;
    allow 192.168.1.0/24;
    deny all;
    if ($http_authorization != "Bearer {token}") {{ return 401; }}
    location = /v1/models {{
        if ($request_method != GET) {{ return 405; }}
        proxy_set_header Authorization "Bearer {key}";
        proxy_pass http://192.168.1.142:9090;
    }}
    location = /v1/chat/completions {{
        if ($request_method != POST) {{ return 405; }}
        proxy_set_header Authorization "Bearer {key}";
        proxy_read_timeout 110s;
        proxy_buffering off;  # Streamed answers
        proxy_pass http://192.168.1.142:9090;
    }}
    location / {{ return 404; }}
}}
'''
with pathlib.Path("/etc/nginx/conf.d/android-llm.conf").open("x") as f:
    f.write(config)
PY
sudo nginx -t && sudo systemctl reload nginx
```

This configuration is a functional candidate, not a hardened release. In
particular, review upstream response headers, backend model restrictions,
logging and firewall enforcement before production use.

## 4. Validate gateway

```bash
curl -sS --max-time 10 --cacert ~/.secrets/opencode-tls/server.crt \
  -o /dev/null -w '%{http_code}\n' https://192.168.1.121:9443/v1/models

curl -fsS --max-time 120 --cacert ~/.secrets/opencode-tls/server.crt \
  -H @<(printf 'Authorization: Bearer %s\n' "$(cat ~/.secrets/opencode-bridge-token)") \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen4-35b-a3b-mtp","messages":[{"role":"user","content":"Hallo"}],"stream":false}' \
  https://192.168.1.121:9443/v1/chat/completions
```

Expected: 401 without token, successful synthetic generation with valid token.
Never disable TLS verification.

## 5. Android setup

Install compatible Android LLM Service and LocalChat APKs. Build each with bash ./gradlew test
assembleDebug, then install the debug APK as an update with adb install -r.
In Android LLM Service, open the Remote tab and use the listed server or Add server.
Configure the following:

- HTTPS URL: https://192.168.1.121:9443/v1
- Model ID: qwen4-35b-a3b-mtp
- Bearer token: the gateway token, not the backend key
- SHA-256 certificate fingerprint: the verified fingerprint from step 1
- Temperature: empty for the setting of the server; try 0.3 if a model mixes languages

Save, then Test connection. If the certificate changes at the same URL,
enter the new fingerprint, save and confirm it; the saved token is kept. A new
URL always needs the token again. The example certificate expires after 365 days. Grant LocalChat
network access explicitly. Open LocalChat settings and select the profile
with the name of the server.
Send synthetic messages and restart the app to verify history and selection.
A missing fingerprint causes TLS rejection with a self-signed certificate.
If a service update breaks the binder connection, reopen LocalChat.

## 6. Release gates and rollback

Positive gateway and phone generation tests, chat persistence and provider
selection persistence were observed on the owner's device. Automated
tests cover a wrong fingerprint and a wrong hostname (LanCertificateTrustTest).
Test a wrong token, revoked client access, forbidden methods and out-of-subnet
traffic on your own installation. Verify that only intended
clients can reach the backend and that no prompt data is logged or retained
unexpectedly. Resolve the cleartext upstream hop before sensitive coaching data.

To disable this gateway, move only its config outside the included directory,
run nginx -t, then reload Nginx. Do not remove unrelated services. Revoke
LocalChat network access in the Android service if needed. Rotate credentials
if exposure is suspected.
