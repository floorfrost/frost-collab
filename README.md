# FrostCollab — Frost Launcher × Paper 1.21.11 - 26.4+ Integration

Separate collab workspace keeping server/API files out of the Frost Launcher repository.

## Structure
- `verify-api/` — Signed session verification API (Node 22+ standalone/Docker or Vercel + Upstash Redis REST).
- `paper-plugin/` — `FrostCollab` universal Paper 1.21.11+ plugin (supports 1.21.11, 26.1, 26.2, 26.3, 26.4+, Java 21+, Gradle 9.1+, ViaBackwards + GeyserMC + offline-mode safe).
- Frost Launcher client integration lives in `Minecraft lancher/fl-runtime/launch/pluginFrostPresence.ts`.

---

## 1. Deploy `verify-api`
Generate 3 random secrets first (for `CLIENT_SIGNING_SECRET`, `SERVER_API_KEY`, and `IP_HASH_SALT`).

### Option A: Node 22 / VPS / Docker (Persistent in-memory store)
```bash
cd verify-api
cp .env.example .env   # fill in CLIENT_SIGNING_SECRET, SERVER_API_KEY, IP_HASH_SALT
npm start
```

### Option B: Vercel + Upstash Redis REST
1. Deploy `verify-api/` to Vercel.
2. Add environment variables: `CLIENT_SIGNING_SECRET`, `SERVER_API_KEY`, `IP_HASH_SALT`, `UPSTASH_REDIS_REST_URL`, `UPSTASH_REDIS_REST_TOKEN`.

---

## 2. Configure Frost Launcher
Either set environment variables before starting/building Frost Launcher:
- `FROST_VERIFY_API_URL=https://your-verify-api.example.com`
- `FROST_CLIENT_SIGNING_KEY=<same CLIENT_SIGNING_SECRET>`

Or drop a `frost-collab.json` file inside the launcher's AppData folder (`%APPDATA%\fl-launcher\frost-collab.json` or your `LAUNCHER_NAME` directory):
```json
{
  "apiUrl": "https://your-verify-api.example.com",
  "clientSecret": "<same CLIENT_SIGNING_SECRET>"
}
```
*(For permanent production releases, you can also set `DEFAULT_FROST_VERIFY_API_URL` and `DEFAULT_FROST_CLIENT_SIGNING_KEY` in `fl-runtime/launch/pluginFrostPresence.ts`.)*

---

## 3. Build & Install `FrostCollab.jar` on Paper 1.21.11 - 26.4+
### Build `.jar`
- **Via GitHub Actions (recommended if JDK 21 isn't installed locally):** Push `Frost-Collab/` to GitHub and download `FrostCollab-1.4.0.jar` from the `Build FrostCollab Plugin & Test Verify API` workflow artifact (or download it from GitHub Releases).
- **Locally (requires JDK 21 + Gradle 9.1+; JDK 25 only needed to compile-check against Paper 26.x APIs):**
  ```bash
  cd paper-plugin
  gradle build
  ```
  Output lands at `paper-plugin/build/libs/FrostCollab-1.4.0.jar`.

### Partner Server Setup (`plugins/FrostCollab/config.yml`)
1. Drop `FrostCollab-1.4.0.jar` into the Paper `plugins/` folder (1.21.11 or 26.1+) and restart once.
2. Edit `plugins/FrostCollab/config.yml`:
   - Set `verify-api.url` to your deployed `verify-api` URL.
   - Set `verify-api.server-api-key` to `SERVER_API_KEY`.
   - Set `verify-api.ip-hash-salt` to `IP_HASH_SALT`.
   - If the server uses **AuthMe**, set `offline-security.require-auth-plugin-login: true`.
   - If the server uses **TAB / LuckPerms** for tab/nametag formatting, set `apply-scoreboard-nametag: false` and `apply-tab-list-name: false`, then insert `%frost_tag%` into TAB.
3. Run `/frostcollab reload` — or preview effects in-game immediately with `/frostcollab test <player>`!

### Dual-Stack IPv4/IPv6 Note (Offline Mode)
When `IP_MATCH_MODE=strict`, both Frost Launcher and the Minecraft client must reach the server/API over the same IP family (usually IPv4). If players on dual-stack ISPs connect to Minecraft over IPv4 while Electron hits `verify-api` over IPv6, either host `verify-api` on an IPv4-only hostname or set `IP_MATCH_MODE=username_only` in `verify-api`.
