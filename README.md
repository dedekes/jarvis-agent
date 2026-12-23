# JARVIS Agent

Android personal AI agent hub inspired by Muse by Meta — zero external dependencies, built with native Android SDK + Kotlin.

## Features
- **Multi-Agent Hub (`Agents` tab)**: Connect multiple AI agents & accounts with isolated API keys, base URLs, models, Memory, Soul instructions, and conversation history (no collisions between API accounts).
- **Built-in Presets**:
  - `JARVIS · GPT-6 Astra` / `GPT-6.3 Astra` (Responses API)
  - `JARVIS · GPT-6.2 Sol` (Responses API)
  - `Hermes / OpenClaw Gateway` (OpenAI-compatible Chat Completions API)
  - `Muse / Web Agent Account` (WebView workspace with cookie-reset controls)
- **Parallel Compare (`⇄`)**: Send one prompt to multiple API agents simultaneously (e.g., GPT Astra vs GPT Sol) and stream their responses side-by-side.
- **Approval Safe Mode**: Optional confirmation prompt before sending requests on any agent profile.
- **Memory & Soul (per-agent)**: Edit facts/context and persona instructions independently for each agent.
- **Skills (`SKILL.md` / ZIP)**: Download public skill packages from GitHub (compatible with OpenClaw/Hermes skill repos).
- **Control Hub**: Timestamped Activity Log (never logs API keys or tokens) + local Connectors manager.

## Web Account Note
Android WebView shares one cookie jar per app process. When using multiple web-based accounts (such as multiple Meta Muse web logins), tap **Clear cookies** in the Browser tab before switching accounts, or run a second copy inside Android **Work Profile** (e.g., Shelter / Island) for simultaneous sessions.

## Build
GitHub Actions builds a debug APK (`jarvis-debug-apk`) on every push to `main`/`master` or manual dispatch.
