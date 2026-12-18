# Gemini API and Gemini Nano: what Passbook uses vs. what Google documents now (2026-12-18)

## How this was checked

- I read the app code only. Nothing was edited and nothing was built.
- Web facts come from Google's official pages, fetched on 2026-12-18. The `ai.google.dev/gemini-api/docs/*` and `ai.google.dev/api/*` URLs now return **301 redirects to `aistudio.google.com/docs/*`** (for example `/docs/models`, `/docs/deprecations`, `/docs/pricing`). The citations below use the new URLs.
- Pages were read through a summarising fetch tool, so short quotes may be lightly trimmed.
- **UNVERIFIED** marks anything I could not confirm on an official page.

---

## 1. What the app uses today

| Item | Where | Value |
|---|---|---|
| Default cloud model | `ai/Gemini.kt:33` `GeminiCloud.DEFAULT_MODEL` (also the default in `ai/Secrets.kt:63`) | `gemini-3.5-flash-lite` |
| Fallback models, tried in order | `ai/Gemini.kt:35` `FALLBACK_MODELS` | `gemini-3.6-flash`, then `gemini-3.1-flash-lite` |
| Who uses the fallbacks | `ai/Pipeline.kt:96` (email extraction), `ask/AskModels.kt:94` (agent), `statements/Statements.kt:302,374,456` | Same list everywhere |
| API version and endpoint | All three calls in `Gemini.kt` | `POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent`, with the key in the `x-goog-api-key` header |
| `GeminiCloud.ask` (statements, cloud query model) | `Gemini.kt:43-62` | `generationConfig`: `responseMimeType: "application/json"`, `temperature: 0`, `maxOutputTokens: 32000`. No schema. No thinkingConfig. Timeouts: connect 20 s, read 180 s |
| `GeminiCloud.generate` (agent tool calling) | `Gemini.kt:69-89` | `systemInstruction`, `contents`, `tools` (`functionDeclarations`), `toolConfig.functionCallingConfig.mode = "AUTO"`, `temperature: 0.2`, `maxOutputTokens: 2048`. No thinkingConfig. Timeouts: connect 20 s, read 60 s. The reply's `content` is returned unchanged, so `thoughtSignature` survives. |
| `GeminiCloud.extract` (email batch of 8) | `Gemini.kt:92-117`, `Pipeline.kt:103` `chunked(8)` | `responseMimeType: "application/json"`, `temperature: 0`. No schema: the fields are described in prose (`FIELDS`). No maxOutputTokens. Code fences are stripped by hand. Timeouts: connect 20 s, read 90 s |
| Retry and fallback | `Pipeline.kt:27-49` | Pauses of 0 / 4 / 12 / 30 s on 429 and 5xx. A 404 moves to the next model. 400/401/403 is treated as a bad key and stops the cloud for the run. |
| Agent limits | `ask/Agent.kt:77-84` | 45 s per round (`withTimeoutOrNull`), at most 6 rounds and 5 calls per reply. `functionResponse` carries `name` and `response`, **but no `id`** (`Agent.kt:145,173`). |
| Tool schema | `ask/AgentTools.kt:47-84` | `parameters` written in OpenAPI style (`"type":"STRING"`, `"OBJECT"`, `enum`) |
| On-device library | `app/build.gradle.kts:95` | `com.google.mlkit:genai-prompt:1.0.0-beta4` |
| On-device usage | `ai/OnDevice.kt` | `Generation.getClient()`, `checkStatus()` mapped to Ready / Downloadable / Downloading / Unavailable, `download()`, `isSystemPromptAvailable()`, `generateContentRequest(SystemInstruction, TextPart){temperature, topK=10, candidateCount=1, maxOutputTokens}`. Runs only in the foreground, one request at a time (Mutex), and a quota error switches Nano off for the rest of the process. Email extraction uses 400 output tokens, a 45 s timeout, the email cut to 1000 chars, and a regex to pull out the JSON (`Gemini.kt:139-148`). |
| Build toolchain | root `build.gradle.kts` | Kotlin 2.3.21, KSP 2.3.6, AGP 8.9.0, minSdk 29 |

---

## 2. Findings from official sources

### 2.1 Models, deprecations and shutdowns

Source for this section: deprecations page https://aistudio.google.com/docs/deprecations and models page https://aistudio.google.com/docs/models.

| Model id | Status | Released | Shutdown | Replacement |
|---|---|---|---|---|
| `gemini-3.8-flash` | Stable. The newest 3.x Flash. | 2026-09-02 | None announced | — |
| `gemini-3.7-flash` | Retired; requests route automatically to 3.8 Flash | 2026-08-13 | N/A | `gemini-3.8-flash` |
| **`gemini-3.6-flash`** (app fallback 1) | Stable. The models page calls it "previous-generation Flash". | 2026-07-21 | None announced | — |
| **`gemini-3.5-flash-lite`** (app default) | Stable. Fastest 3.5 model. | 2026-07-21 | None announced | — |
| `gemini-3.5-flash` | Retired; routes to 3.6 Flash | 2026-05-19 | N/A | `gemini-3.6-flash` |
| **`gemini-3.1-flash-lite`** (app fallback 2) | Stable but deprecated | 2026-05-07 | **2027-05-07** | `gemini-3.5-flash-lite`. The page does **not** say requests will route automatically. |
| `gemini-2.5-flash` / `gemini-2.5-pro` | Routed since 2026-12-01 | — | 2026-12-01 | `gemini-3.5-flash-lite` / `gemini-3.8-flash` |
| `gemini-2.5-flash-lite` | Not deprecated. Only accounts that used 2.5 before can call it (changelog, 2026-09-18). | 2025-07-22 | None | — |
| `gemini-4-hydrogen` | GA 2026-11-12. Has a free tier. 1M context, 64K output. | 2026-11-12 | None | — |
| `gemini-4-carbon`, `gemini-4-neon` | GA, paid only | Nov 2026 | None | — |

- Model detail pages for `gemini-3.5-flash-lite` and `gemini-3.8-flash` both list: 1,048,576 input tokens, 65,536 output tokens, and support for structured outputs, function calling, thinking, caching and Batch. Sources: https://aistudio.google.com/docs/models/gemini-3.5-flash-lite and https://aistudio.google.com/docs/models/gemini-3.8-flash
- The models page mentions `latest` aliases such as `gemini-flash-latest`, but no table lists one. What these aliases point to is **UNVERIFIED**. Source: https://aistudio.google.com/docs/models
- Changelog, 2026-11-02: the routed 2.5 models come with breaking changes. `thinking_level` replaces `thinking_budget`, sampling parameters and prefilled model turns are removed, and thought-signature validation changed. Source: https://aistudio.google.com/docs/changelog

### 2.2 Sampling parameters are deprecated (affects every cloud call the app makes)

- Changelog, 2026-07-21, verbatim: "The sampling parameters `temperature`, `top_p` and `top_k` are now deprecated." Source: https://aistudio.google.com/docs/changelog
- The API reference says of temperature, topP and topK: "no longer supported and is silently ignored on Gemini 3.6 Flash and newer models." Source: https://aistudio.google.com/api-reference/generate-content
- The Gemini 3.6 guide says a future model "may return HTTP `400` for any custom value". It also says `top_k` or an out-of-range value already returns 400 on the Interactions API. Source: https://aistudio.google.com/docs/whats-new-gemini-3.6
- Whether `gemini-3.5-flash-lite` also ignores temperature is **UNVERIFIED**. The reference says "3.6 Flash and newer", and 3.5 Flash-Lite shipped the same day.
- A request that ends with a model turn (prefill) now returns 400. The app never ends `contents` with a model turn, so it is fine. Source: https://aistudio.google.com/docs/whats-new-gemini-3.6

### 2.3 Structured output

Source: https://aistudio.google.com/docs/structured-output?generate-content=true (redirect target of `ai.google.dev/gemini-api/docs/generate-content/structured-output`)

- **Recommended field.** The doc says to set `response_json_schema`, "or `responseFormat.text.schema` in REST". Its REST example sends `generationConfig.responseFormat.text = { mimeType: "APPLICATION_JSON", schema: {...} }`. The page does not mention the older `responseSchema` (OpenAPI subset) at all.
- The Batch doc still shows `response_mime_type` with `response_schema`. Source: https://aistudio.google.com/docs/batch-api
- The API reference page I fetched gives contradictory notes on these fields. So whether `responseSchema` is formally deprecated is **UNVERIFIED**. `responseJsonSchema` is the documented current path.
- **Supported JSON Schema subset:**
  - Types: `string`, `number`, `integer`, `boolean`, `object`, `array`, and `null` (through a type array such as `["string","null"]`). `title` and `description` are honoured.
  - object: `properties`, `required`, `additionalProperties`
  - string: `enum`, `format` (`date-time`, `date`, `time`)
  - number and integer: `enum`, `minimum`, `maximum`
  - array: `items`, `prefixItems`, `minItems`, `maxItems`
  - `anyOf` is enforced only when the node has no sibling `type`. `oneOf` behaves like `anyOf`. `allOf` is ignored.
  - Unsupported keywords are ignored. Very large or deeply nested schemas return `400 INVALID_ARGUMENT`. No numeric limits are published.
- **Enums:** supported for strings, numbers and integers.
- **Property order:** "the model will produce outputs in the same order as the keys in the schema." An explicit `propertyOrdering` is needed only for Gemini 2.0 models.
- **Supported models:** 4 Carbon, Neon and Hydrogen; 3.8 Flash; 3.6 Flash; 3.5 Flash-Lite; 3.1 Flash-Lite; 3.1 Pro Preview; 2.5 Flash-Lite; and 2.0 (which needs `propertyOrdering`).
- **Combining with tools:** structured output plus function calling or built-in tools is "Preview", and only for Gemini 4 and Gemini 3 models.

### 2.4 Function calling

Source: https://aistudio.google.com/docs/function-calling?generate-content=true

- Declarations: "a select subset of the OpenAPI schema format" with `parameters`. The page also shows `parameters_json_schema`. The app's OpenAPI-style `parameters` is still valid.
- Modes:
  - `AUTO` is the default when only function declarations are sent.
  - `VALIDATED` is the default when built-in tools or structured outputs are also enabled; it enforces the schema.
  - `ANY` forces a function call. `NONE` forbids one.
- Function response `id`: "Always include the exact `id` from the `function_call` in your `function_response` so the API can map the result to the correct request." The API now always returns `id` for Gemini 3 models. **The app does not send `id` back** (`Agent.kt:145,173`).
- Thought signatures: "passing back thought signatures is mandatory for function calling." The app already sends `parts` back unchanged, which is correct. The exact error returned when a signature is missing is **UNVERIFIED**.
- Thinking doc: "Don't merge one part with a signature with another part without a signature"; "Return the entire response with all parts back to the model". The app complies. Source: https://aistudio.google.com/docs/thinking?generate-content=true

### 2.5 Thinking configuration

Sources: https://aistudio.google.com/docs/thinking?generate-content=true, https://aistudio.google.com/docs/thinking, https://aistudio.google.com/docs/whats-new-gemini-3.6

- REST field: `generationConfig.thinkingConfig.thinkingLevel`. It is "required for Gemini 4 and recommended for Gemini 3 models". `thinkingBudget` is the Gemini 2.5 field.
  - On Gemini 4, `thinkingBudget` sent alone "maps to the nearest `thinkingLevel`".
  - Sending `thinkingBudget` and `thinkingLevel` together returns 400.
  - What `thinkingBudget` does on 3.x models is **UNVERIFIED**.
- Defaults and allowed levels by model:

| Model | Default level | Allowed levels |
|---|---|---|
| `gemini-3.5-flash-lite` | minimal | minimal / low / medium / high |
| `gemini-3.6-flash` | **medium** | minimal / low / medium / high |
| `gemini-3.8-flash` | medium | low / medium / high. **`minimal` returns an error.** |
| `gemini-4-hydrogen` | high | low / medium / high / xhigh |

- For "fact retrieval or classification", the doc says to "Use minimal thinking". It warns that high levels "can cause overthinking or exhaust `max_output_tokens` on simpler prompts such as text or JSON extraction".
- Thinking tokens are billed as output: "Pricing is based on the full thought tokens the model needs to generate."
- Effect on the app: when extraction falls back to `gemini-3.6-flash`, it currently thinks at **medium** by default, which means more latency and more output tokens than needed. The size of that latency is **UNVERIFIED**; no numbers are published.

### 2.6 Pricing, free tier and data use

Source: https://aistudio.google.com/docs/pricing (USD per 1M tokens, Standard tier; output price includes thinking tokens)

| Model | Free tier | Input | Output | Batch in / out | Context-cache read |
|---|---|---|---|---|---|
| `gemini-3.5-flash-lite` | Yes | $0.30 | $2.50 | $0.15 / $1.25 | $0.03, plus $1.00 per 1M per hour storage (not on free tier) |
| `gemini-3.6-flash` | Yes | $0.75 → **$1.50 from 2027-01-01** | $3.75 → **$7.50 from 2027-01-01** | $0.375 / $1.875 (doubles in 2027) | $0.075 → $0.15 |
| `gemini-3.8-flash` | Yes | Same as 3.6 Flash, including the 2027 doubling | | | |
| `gemini-3.1-flash-lite` | Yes | $0.25 | $1.50 | $0.125 / $0.75 | $0.025 |
| `gemini-4-hydrogen` | Yes | $1.50 | $7.50 | $0.75 / $3.75 | $0.075 (implicit caching only) |
| `gemini-2.5-flash-lite` | Yes | $0.10 | $0.40 | $0.05 / $0.20 | $0.01 |

- **Free-tier data use.** The pricing page's "Used to improve our products" row says **Yes** for every free-tier model and **No** on the paid tier.
- The terms add that on Unpaid Services Google uses the content "to provide, improve, and develop" its products, that "human reviewers may read, annotate, and process your API input and output", and: "Do not submit sensitive, confidential, or personal information to the Unpaid Services."
- On paid services, prompts are logged "for a limited period" only for abuse detection. The retention period is not stated.
- Users must be 18 or older. In the EEA, UK and Switzerland only Paid Services may be offered to users.
- Source for the three points above: https://aistudio.google.com/docs/terms
- **Paid-tier request storage.** Changelog, 2026-10-26: new paid-tier projects now "store requests by default (`store=true`)". To opt out, "set `store=false` on individual requests" or switch logging off in the Logs and Datasets settings. Where `store` goes in a generateContent REST body is **UNVERIFIED**; it is presumably a top-level field. Source: https://aistudio.google.com/docs/changelog
- **Free-tier rate limits (RPM, TPM, RPD):** not published in the docs. "Rate limits ... can be viewed in Google AI Studio." So the numbers are **UNVERIFIED**.
  - Tier 1 Batch enqueued tokens: 10M for 3.5 Flash-Lite and 3.1 Flash-Lite; 3M for 3.6 Flash, 3.8 Flash and 4 Hydrogen.
  - Concurrent batch requests: 100.
  - Source: https://aistudio.google.com/docs/rate-limits

### 2.7 Batch API and context caching (for bulk classification)

- **Batch API.** Source: https://aistudio.google.com/docs/batch-api
  - Endpoint: `POST /v1beta/models/{model}:batchGenerateContent`.
  - Inline requests are fine up to a 20 MB total. A JSONL file through the File API can be up to 2 GB.
  - Price: "50% of the standard interactive API cost".
  - Turnaround target is 24 h, "in majority of cases ... much quicker". Jobs expire after more than 48 h.
  - Structured output and context caching work in batch.
  - Results can be polled with `GET /v1beta/batches/{id}`, or received through `batch.succeeded` / `batch.failed` webhooks.
- **Implicit caching.** Source: https://aistudio.google.com/docs/caching
  - On by default for 2.5 and newer models.
  - Minimum prefix: **4,096 tokens** for 3.6 Flash and 3.8 Flash. The minimum for 3.5 Flash-Lite is **UNVERIFIED**.
  - 90% off cached input on 3.6 and 3.8 Flash.
  - "The first token that differs between two requests breaks the cache."
  - Cached tokens are reported in `usageMetadata.cachedContentTokenCount`.
- **Explicit caches.** Only for Gemini 3 and 2.5 on generateContent; Gemini 4 does not support them. The Gemini 4 cache-pricing change on 2027-01-12 does not affect 3.x.
- **What this means for the app.** The shared prefix of `extract` (rules plus `FIELDS`) is far below 4,096 tokens, so implicit caching will rarely trigger and explicit caching is not worth its storage cost. Batch is worthwhile only for a big first-time history import, where waiting up to 24 h is acceptable. It does not fit the half-hourly interactive sync.

### 2.8 Gemini Nano through the ML Kit GenAI Prompt API

- **Version.** Google Maven (`https://dl.google.com/android/maven2/com/google/mlkit/genai-prompt/maven-metadata.xml`) lists **`1.0.0` as latest and release** (updated 2026-12-07). Versions after the app's beta4 are `1.0.0-beta5` and `1.0.0`. `genai-common` is also at 1.0.0.
- **Release notes.** Source: https://developers.google.com/ml-kit/release-notes
  - beta5 (2026-10-26): Function Calling (Preview). Requires Kotlin 2.3 or newer.
  - 1.0.0 (2026-12-08): the Prompt API is GA. "System instructions and thinking mode are part of the GA API." Prefix caching, session caching (`sessionId`), structured output and function calling stay experimental and need `@OptIn(ExperimentalGenAiApi::class)`.
  - 1.0.0 is "a source-breaking change for Kotlin callers that upgrade from 1.0.0-beta5". Minimum Kotlin is 2.0.
  - Exactly which APIs were renamed or removed is **UNVERIFIED**. In particular, whether `isSystemPromptAvailable()`, `candidateCount` and `topK` still exist was not confirmed.
- **Status check and download.** Source: https://developers.google.com/ml-kit/genai/prompt/android/get-started
  - `checkStatus()` returns `FeatureStatus` UNAVAILABLE / DOWNLOADABLE / DOWNLOADING / AVAILABLE.
  - `download()` emits `DownloadStarted`, `DownloadProgress`, `DownloadCompleted` and `DownloadFailed`.
  - `warmup()` (optional) loads Nano into memory to cut first-call latency.
- **Token and request limits.** Same source.
  - Input is "typically 4,000 tokens or approximately 3,000 English words". Query the device's limit with `getTokenLimit()`; measure a request with `countTokens`.
  - Avoid outputs longer than 4K tokens. Up to 10 images per request.
  - minSdk 26. Not supported on devices with an unlocked bootloader. "AICore enforces an inference quota per app."
- **Foreground only and errors.** Source: https://developers.google.com/ml-kit/genai
  - Every GenAI API except Embeddings is foreground-only. Calls from the background, including from a foreground service, can fail with `BACKGROUND_USE_BLOCKED`.
  - `BUSY`: wait `retryDelay` if it is greater than zero, otherwise back off exponentially "up to 5-10 times".
  - `PER_APP_BATTERY_USE_QUOTA_EXCEEDED`: "Don't retry in a loop". Pause for `retryDelay`, or 1 hour if it is zero.
- **Devices.** Same source.
  - Direct model access runs on devices with Gemini Nano 2, 3 or 4 (Pixel, Samsung Galaxy, OPPO, vivo, Xiaomi and others). `getBaseModelName()` reports which model is active.
  - Output can differ between Nano versions.
  - System instructions need **Nano V3 or newer**. Source: https://developers.google.com/ml-kit/genai/prompt/android/system-instructions
  - The full device list was not fetched (**UNVERIFIED**).
- **Structured output (experimental).** Source: https://developers.google.com/ml-kit/genai/prompt/android/structured-output
  - Requirements: minSdk 26, Kotlin 2.0 or newer, KSP 2.3.6 or newer.
  - Dependencies: `com.google.mlkit:genai-schema:1.0.0` and `ksp("com.google.mlkit:genai-schema-compiler:1.0.0")`.
  - Annotate classes with `@Generable` and properties with `@Guide`. Use `enumValues` on a String to limit its values.
  - Check support with `getAvailableFeatures()`, which should contain `Feature.STRUCTURED_OUTPUT`.
  - Request with `generateTypedContentRequest(generateContentRequest, outputClass = X::class)` and read `typedResponse.candidates.firstOrNull()?.response`.
  - Error codes: -104 (bad schema), -105 (parse or constraint failure), -106 (`STRUCTURED_OUTPUT_MAX_TOKENS_ERROR`).
  - ProGuard keep rules may be needed.
- **Other.**
  - Thinking-mode configuration names for Nano are **UNVERIFIED**; the page did not load.
  - The on-device Decisions API ("typed questions ... with calibrated probabilities") might suit category classification. Details are **UNVERIFIED**.
  - Firebase AI Logic Hybrid API can fall back automatically from Nano to cloud Gemini. Source: https://developer.android.com/ai/gemini-nano

---

## 3. App vs. current recommendation: suggested changes

| # | Area | App today | Recommendation | Code change | Risk if left | Risk of change |
|---|---|---|---|---|---|---|
| 1 | Fallback model 2 | `gemini-3.1-flash-lite` | It is deprecated with **shutdown on 2027-05-07** and no automatic routing announced. Replace it, or drop it since 3.5 Flash-Lite is already the default. | `ai/Gemini.kt:35`: set `FALLBACK_MODELS = listOf("gemini-3.8-flash", "gemini-3.6-flash")` or similar, and remove `gemini-3.1-flash-lite`. | Medium. After shutdown, every fallback attempt wastes up to 4 retries before the 404 path. `Pipeline.kt:38` does handle 404 by moving on. | Low |
| 2 | Fallback model 1 | `gemini-3.6-flash` | Still stable, but "previous generation". `gemini-3.8-flash` is the current Flash. **Both double in price on 2027-01-01** ($1.50 / $7.50). | `Gemini.kt:35`: prefer `gemini-3.8-flash`. | Low | Low. 3.8 rejects `thinkingLevel: minimal` (see #4). |
| 3 | Default model | `gemini-3.5-flash-lite` | Current stable Flash-Lite, no shutdown announced. Keep it. Note it costs $0.30 / $2.50, against $0.10 / $0.40 for 2.5 Flash-Lite. | None | — | — |
| 4 | Thinking | No `thinkingConfig` anywhere | Set `thinkingConfig.thinkingLevel` per model. For extraction and statements: `minimal` on 3.5 Flash-Lite and 3.6 Flash, `low` on 3.8 Flash and Gemini 4 (minimal is an error there). For the agent: `low` or the model default. | `Gemini.kt:46,75,101`: add `generationConfig.thinkingConfig.thinkingLevel` from a small `levelFor(model, task)` helper. | Medium. A fallback to 3.6 Flash thinks at medium today, which is slower and spends output tokens. `ask` allows 32000 output tokens, so it will not truncate. | Low–medium. A wrong level for a model returns 400, which `Pipeline.kt:37` currently reads as "key rejected" and **stops the cloud for the run**. |
| 5 | Error mapping | Every 400 is treated as a bad key (`Pipeline.kt:37`) | A 400 can also mean a bad schema, a bad thinking level, or (in future) sampling parameters. Separate 400 INVALID_ARGUMENT from 401/403. Use the `error.status` and `error.message` text. | `Pipeline.kt:37`, `AskModels.kt:~100` | Medium. A request-shape error looks to the user like "key rejected". | Low |
| 6 | Sampling | `temperature: 0` / `0.2` sent | Deprecated since 2026-07-21 and silently ignored on 3.6 Flash and newer. Future models may return 400. Remove it from cloud requests. | `Gemini.kt:46,75,101`: drop `.put("temperature", …)`. | Low now; 400s later. | Very low. Behaviour on 3.6+ is already "ignored". Behaviour on 3.5-FL is UNVERIFIED. |
| 7 | Structured output (emails) | `responseMimeType` only; schema in prose; fences stripped by hand | Send a JSON Schema: an array of objects with `i` (integer) first, then `type` (enum transaction / balance / fund_purchase / none), `direction` (enum out / in), `account_kind` (enum), `mode` (enum), `category` (enum built from `Categories.outgoing + incoming + ""`), and the other fields as `["string","null"]`. Keep amounts as **strings** so digits are copied exactly. Key order follows the schema. | `Gemini.kt:99-101`: add `responseJsonSchema` (or REST `responseFormat.text.schema` with `mimeType: APPLICATION_JSON`, per the current doc example). Keep the fence-stripping as a guard. | Low–medium. Malformed or extra-key JSON is retried as a 502 today. | Low–medium. Verify the field name against the live endpoint with one curl first. `responseSchema` vs `responseJsonSchema` status is partly UNVERIFIED. Large category enums count toward schema-complexity limits. |
| 8 | Structured output (statements) | `ask()` uses mime type only | Same as #7, with a statement-row schema. | `Gemini.kt:43-46`, `statements/Statements.kt` callers | Low | Low |
| 9 | Function responses | `functionResponse` without `id` | The docs say to always echo the `id` from `functionCall`. | `ask/Agent.kt:145` and `:173`: `.put("id", call.optString("id"))` when it is present. | Medium. Parallel calls (up to 5) can be mapped wrongly. | Very low |
| 10 | Agent timeouts | 45 s per round (`Agent.kt:77`), 60 s HTTP read (`Gemini.kt:78`), model fallback inside the same 45 s (`AskModels.kt:94`) | The fallback model rarely gets any time once the first model is slow. Either give each model its own budget or start fallback earlier (for example on 503 only). With thinking at `low`, rounds should get shorter. | `AskModels.kt:91-104`, `Agent.kt:101` | Low | Low |
| 11 | Data use (privacy) | Bank emails and, in Ask, the ledger context are sent with the owner's **own key**. The consent text (`ai/Consent.kt`) does not mention free tier vs paid. | Free-tier ("Unpaid Services") content **is used to improve Google products and may be read by human reviewers**. The terms say not to submit personal information there. Tell the owner this before a key is saved, and recommend a billing-enabled (paid) key. Also add `store: false` to requests: new paid projects store requests by default since 2026-10-26. Field placement is UNVERIFIED. | Consent/key-entry UI copy, `ai/Consent.kt`; `Gemini.kt` request bodies (`store`) | **High** (privacy and terms compliance: financial PII on the free tier) | Low. Check that `store` is accepted on v1beta generateContent first. |
| 12 | Bulk classification | 8 emails per synchronous request | For a first full-history import, consider `batchGenerateContent`: 50% price, up to 24 h, inline up to 20 MB, polled from WorkManager. Implicit caching will not help, because the prefix is under 4,096 tokens. Moving the static instructions into `systemInstruction` and keeping them byte-identical is free and could help if chunks grow. | New `GeminiBatch` next to `Gemini.kt`; `Pipeline.run` would branch only for large backlogs. | — | Medium. Adds a job lifecycle and async results. |
| 13 | ML Kit version | `genai-prompt:1.0.0-beta4` | Upgrade to **`1.0.0`** (GA, 2026-12-08). The toolchain already meets beta5's Kotlin 2.3 requirement (Kotlin 2.3.21). 1.0.0 is source-breaking for Kotlin callers, and the exact changes are UNVERIFIED, so expect compile fixes in `OnDevice.kt` (`isSystemPromptAvailable`, `topK`, `candidateCount` usage unconfirmed). | `app/build.gradle.kts:95`; fix `ai/OnDevice.kt:62-69` | Low–medium. Beta artifacts are no longer the latest. | Medium. Compile and behaviour changes; test on Nano V2 and V3 devices. |
| 14 | Nano system prompt | `isSystemPromptAvailable()`, otherwise the instruction goes in the prompt | Docs: system instructions need Nano V3 or newer. Keep the fallback. After upgrading, confirm the 1.0.0 check API (`getAvailableFeatures()` may be the replacement; UNVERIFIED). | `OnDevice.kt:62` | Low | Low |
| 15 | Nano JSON | Regex `\{…\}` on free text (`Gemini.kt:146`) | Experimental typed structured output: a `@Generable` class with `@Guide(enumValues=…)`, `generateTypedContentRequest(outputClass=…)`, gated on `Feature.STRUCTURED_OUTPUT`. Map -105 and -106 to `Why.Failed` / `Why.TooLarge`. Add genai-schema 1.0.0 and the KSP compiler. ProGuard keep rules are needed because release is minified. | `ai/Gemini.kt` (`GeminiNano.extract`), `ai/OnDevice.kt` (typed variant), `app/build.gradle.kts`, `proguard-rules.pro` | Low | Medium. Experimental API needing opt-in; may change. |
| 16 | Nano limits | Email cut to 1000 chars; 400 output tokens; 45 s timeout | Fits the documented ~4,000-token input limit. Could use `getTokenLimit()` / `countTokens` instead of a fixed cut, and `warmup()` before a batch of on-device reads. | `ai/OnDevice.kt` | Low | Low |
| 17 | Nano quota and busy handling | Quota sets `quotaSpent` for the whole process; Busy gets fixed 1.5 s × 2^n backoff with at most 3 errors | Docs: honour `retryDelay`. For quota, pause `retryDelay` or 1 h, then try again. For BUSY, 5–10 retries with backoff. | `OnDevice.kt:73`, `Pipeline.kt:136-137` | Low (the current code is conservative) | Low |
| 18 | Foreground-only | Handled (`OnDevice.foreground`) | Matches the docs: blocked in the background, including from a foreground service. No change. | — | — | — |

---

## 4. Not verified

- The exact REST field Google prefers long-term: `responseJsonSchema` or `responseFormat.text.schema`. Whether `responseSchema` is formally deprecated.
- Whether `temperature` is ignored on `gemini-3.5-flash-lite`.
- What `thinkingBudget` does on Gemini 3.x.
- The thinking default for 3.8 Flash beyond "medium" in the Interactions table.
- Where `store` goes in a generateContent REST body.
- Free-tier RPM, TPM and RPD numbers.
- The implicit-cache minimum for 3.5 Flash-Lite.
- What `latest` aliases point to.
- The renamed or removed APIs in genai-prompt 1.0.0.
- How thinking mode is configured for Nano.
- The full Nano device list.
- Details of the Decisions API.
