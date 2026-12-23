# JARVIS Agent

Android personal AI agent hub inspired by Muse by Meta — native Android SDK + Kotlin,
programmatic UI (no Compose), and only free/open-source dependencies (see
[docs/LIBRARIES.md](docs/LIBRARIES.md) for what is used and what was rejected, and why).

## Features
- **Multi-Agent Hub (`Agents` tab)**: Connect multiple AI agents & accounts with isolated API keys, base URLs, models, Memory, Soul instructions, and conversation history (no collisions between API accounts).
- **Built-in Presets**:
  - `JARVIS · GPT-6 Astra` / `GPT-6.3 Astra` (Responses API)
  - `JARVIS · GPT-6.2 Sol` (Responses API)
  - `Hermes / OpenClaw Gateway` (OpenAI-compatible Chat Completions API)
  - `Muse / Web Agent Account` (WebView workspace with cookie-reset controls)
- **9Router Hub (`Router` tab)**: Auto-fallback chain across agents, round-robin multi-account
  rotation, RTK-style token saver (compacts older context), per-agent health checks with
  latency, 429 cooldown tracking, request/token stats, and a catalog of 12 free/cheap
  provider presets (OpenRouter Free, Groq, Gemini, Cerebras, NVIDIA NIM, Mistral,
  GitHub Models, Hugging Face, DeepSeek, SiliconFlow, Ollama local, 9Router local).
  You supply your own keys — no leaked/shared keys are bundled.
- **Parallel Compare (`⇄`)**: Send one prompt to multiple API agents simultaneously (e.g., GPT Astra vs GPT Sol) and stream their responses side-by-side.
- **Markdown replies**: Assistant answers render natively (headings, code, tables,
  strikethrough) via Markwon — no WebView needed for chat.
- **Approval Safe Mode**: Optional confirmation prompt before sending requests on any agent profile.
- **Memory & Soul (per-agent)**: Edit facts/context and persona instructions independently for each agent.
- **Beginner wizard**: While no API agent is configured, Chat shows a 3-step
  guide (install free presets → paste API key → Check All) with buttons that
  jump straight to each action. Dismissible; re-openable from Control.
- **Skills (`SKILL.md` / ZIP)**: Download public skill packages from GitHub
  (compatible with OpenClaw/Hermes skill repos), enable per agent, and the
  active SKILL.md content is injected into that agent's system prompt for
  chat, compare, and fallback (capped at 8k chars/skill, 24k total).
- **Encrypted settings export/import**: Agents, memory, soul, active skills,
  and router settings to a password-encrypted file (AES-256-GCM +
  PBKDF2-HMAC-SHA256, Storage Access Framework). API keys are included only
  on explicit opt-in (default off). Wrong password fails cleanly.
- **Real token usage**: Provider `usage` fields (Chat Completions and
  Responses API, including streaming final events) are recorded and shown as
  real tokens; estimates are kept separate and marked with `~`.
- **Control Hub**: Timestamped Activity Log (never logs API keys, tokens, or prompt text) + local Connectors manager.

## Security
- API keys and connector tokens are encrypted at rest with AES-256-GCM using a
  non-exportable Android Keystore key (`SecretStore`). Legacy plaintext values are
  migrated transparently on next save.
- Backups/device transfer are disabled for app data (the Keystore key cannot leave
  the device, so restored secrets would be undecryptable anyway).
- Cleartext HTTP is blocked except loopback/LAN (local 9Router/Ollama); public
  providers must use HTTPS — enforced both in the network security config and in code.
- WebView: file/content access off, mixed content blocked, SSL errors cancel the load,
  non-http(s) schemes and downloads blocked. No JavaScript bridge is exposed.
- Skill downloads: HTTPS only, 20 MB cap, zip-slip protection, entry-count cap.

## Web Account Note
Android WebView shares one cookie jar per app process. When using multiple web-based accounts (such as multiple Meta Muse web logins), tap **Clear cookies** in the Browser tab before switching accounts, or run a second copy inside Android **Work Profile** (e.g., Shelter / Island) for simultaneous sessions.

## Build
Requires JDK 17 and Android SDK 35.

```bash
gradle :app:testDebugUnitTest   # unit tests (URL policy, SSE parsing, streaming)
gradle :app:lintDebug           # Android lint
gradle :app:assembleDebug       # debug APK
```

GitHub Actions runs tests + lint and builds a debug APK (`jarvis-debug-apk`)
on every push to `main`/`master`, on pull requests, or manual dispatch.

`web/index.html` is a static UI preview; the Android app is the real client.
In the web preview the API key is kept in `sessionStorage` only.
