# Local HTTP API

An optional OpenAI-compatible endpoint for software that cannot use Binder, such as scripts in Termux. It shares the runtime and the request queue with Binder clients, so no second model copy is loaded.

Turn on **Open to other programs** in the **Phone** tab under **Local HTTP API**, then copy the token. Android shows a notification while the API is listening; it stops the API with one tap. The API does not start by itself after a reboot.

```bash
export TOKEN=...   # from "Copy token"
curl -H "Authorization: Bearer $TOKEN" http://127.0.0.1:11435/v1/models
curl -N -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"model":"auto","stream":true,"messages":[{"role":"user","content":"Hello"}]}' \
  http://127.0.0.1:11435/v1/chat/completions
```

## Supported subset

- `GET /v1/models` and `POST /v1/chat/completions`, with or without `stream`.
- `model`: `auto` (active model), a model ID or an unambiguous model name. The name can be changed in the app, the ID cannot.
- Text messages with the roles `system`, `developer`, `user` and `assistant`. The last message must come from `user`.
- Sampling parameters such as `temperature` are accepted but ignored. Images, tools and `response_format` are rejected with status 400.
- Bodies up to 256 KiB, four parallel connections; generations run one after another.

LAN access is a separate switch and unencrypted. See [`SECURITY.md`](../SECURITY.md).
