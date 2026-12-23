# Library decisions (all free / open source)

Rule: no paid SDKs, services, or APIs. Every dependency below is Apache-2.0
unless noted, from Maven Central / Google Maven.

## Installed

| Library | Version | Why |
|---|---|---|
| OkHttp | 4.12.0 | HTTP/2, connection pooling, clean call cancellation for stop-generation. Replaces hand-rolled HttpURLConnection streaming. |
| kotlinx-coroutines-android | 1.8.1 | Structured concurrency for streaming/health/download work; cancel on destroy. |
| Markwon core + ext-tables + ext-strikethrough | 4.6.2 | Native markdown rendering of assistant replies (tables/strikethrough included). Note: upstream is quiet since 2021; pinned and isolated behind `renderAssistant()` so it can be swapped. |
| LeakCanary (debug only) | 2.14 | WebView + streaming + programmatic UI is a classic leak recipe. Never ships in release. |
| JUnit 4 / MockWebServer / coroutines-test / org.json (test only) | 4.13.2 / 4.12.0 / 1.8.1 / 20240303 | Unit tests for URL policy, SSE parsing, and real streaming against a local fixture server. |

## Rejected / deferred (with reasons)

| Candidate | Decision | Reason |
|---|---|---|
| AndroidX Security Crypto (`EncryptedSharedPreferences`) | **Rejected** | Deprecated by Google (final release 1.1.0, no successor). Secrets are encrypted directly with Android Keystore AES-GCM in `SecretStore` instead — zero dependency. |
| Retrofit | Rejected for now | Few endpoints, dynamic base URLs, SSE doesn't fit its model; zero added value over OkHttp here. |
| kotlinx.serialization / Moshi / Gson | Rejected for now | Built-in `org.json` is sufficient for these payloads; serialization plugin is coupled to the Kotlin version. Revisit if payloads grow typed/tool-call heavy. Gson is in maintenance mode upstream. |
| Coil | Deferred | No native image feature yet; WebView loads images. Add when attachments/avatars land. |
| Room | Deferred | Chat history is simple JSON lists; Room's schema-migration cost isn't earned yet. |
| DataStore | Deferred | Doesn't encrypt secrets by itself; SharedPreferences is fine at this scale. |
| WorkManager | Deferred | Streaming chat is foreground/interactive, not deferrable work. Add for scheduled agent jobs. |
| MockK / Turbine | Deferred | Hand-written fakes and plain assertions are enough; no Flow API is exposed yet. |
| ktlint / detekt | Deferred | `.editorconfig` + Android Lint cover a codebase this size; ktlint 2.x couples to newer Kotlin. |
