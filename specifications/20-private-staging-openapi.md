# Private Swagger/OpenAPI on staging

Deploy a backend image containing Phase 6A first. Normal deployments do not copy or load this optional
overlay. Do not load it in production or add a Caddy route for it. The loopback port reaches the backend,
not just Swagger; keep access restricted to trusted SSH users.

1. Copy `deploy/compose.openapi.yml` from the deployed revision next to `compose.yml` on staging.
2. Verify public `/actuator/health` returns 200 and public `/v3/api-docs` and `/swagger-ui/index.html`
   return 404. Use Docker Engine 28 or newer for localhost-only port publishing.
3. Set `APP_OPENAPI_ENABLED=true` in the private staging `.env` and run on the VPS:

```bash
cd /opt/nevgiu/deploy
base=(docker compose --env-file .env --env-file .images.env -f compose.yml)
# If private observability is already active, uncomment:
# base+=(-f compose.observability.yml)
docs=("${base[@]}" -f compose.openapi.yml)
"${docs[@]}" config --quiet &&
  "${docs[@]}" up -d --no-deps backend
"${docs[@]}" ps backend
"${docs[@]}" port backend 8080
```

Only the backend is recreated; expect a brief interruption. Confirm the port is bound only to
`127.0.0.1:18080` and repeat the public HTTP checks. Disable the overlay if either boundary fails.

From workstation PowerShell, use your existing staging SSH key and destination:

```powershell
ssh -i "$env:USERPROFILE\.ssh\nevgiu_hr_staging" -o ExitOnForwardFailure=yes -N -L 127.0.0.1:18080:127.0.0.1:18080 <staging-user@host>
```

Replace the placeholder before running the command. Keep the tunnel open and browse to
`http://127.0.0.1:18080/swagger-ui.html`. The JSON contract is at `/v3/api-docs` on the same origin.
Neither Swagger UI nor the spec should be reachable at the public API hostname.

To disable it, set `APP_OPENAPI_ENABLED=false` or remove the setting, then recreate the backend without
the OpenAPI overlay, retaining any other active overlay in the base array:

```bash
"${base[@]}" up -d --no-deps --force-recreate backend
"${base[@]}" ps backend
```

Confirm the port is no longer published and public health still returns 200. A normal staging deployment
also omits the overlay; reapply it explicitly only if private inspection is still needed.
