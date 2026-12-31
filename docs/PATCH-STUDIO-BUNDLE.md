# Patch Studio bundle — application log

Source: <https://androidharness-patch-studio.ai.studio> (`/api/patch/download`,
`androidharness-full-upgrade.patch`). Target: `Kusousama/Mochi-Harness`, base
`afc5fce` ("Add read-only project analysis to Keep improving (#206)").

The studio bundle is a mix of drop-in files, shell scripts and **illustrative**
unified diffs. The two `.patch` files use `...` placeholders and reference
helpers that do not exist at `afc5fce`, so they cannot be `git apply`-ed; their
intent is implemented as real edits below. Everything is verified by the GitHub
Actions build (`nightly.yml` on push to `main`, plus the new release workflow).

## Applied

### New tools and libraries (from bundle files)
- `agent/AutoDecisionRouter.kt` — OpenChamber-style 4-bucket prompt classifier.
- `tools/AmdTokenFactoryOcrTool.kt` — AMD Token Factory OCR over the
  OpenAI-compatible multimodal endpoint (`developer.amd.com.cn/radeon/api/v1`).
- `tools/SelfHealingToolArgs.kt` — repairs model arguments before the OCR call
  (`url`/`image`/`image_base64` → `image_url`, default model/mode, token clamp).
- `tools/ToolKeyResolver.kt` — dedicated tool key slot first, then built-in
  provider key pool (works with the chat provider toggled off). Uses
  `KeyStoreManager.localSecret(slot)` for the dedicated slot.
- `context/ContextSavingPipeline.kt` — Headroom/RTK/Delta-reads pipeline.
- `data/cache/RequestCacheOptimizer.kt` — canonical JSON, tool sort, cache
  control/retention fields, append-only deltas.
- `data/update/ComponentUpgradeRegistry.kt` — unified component upgrade spec list.
- `projects/OpenProjectWizard.kt` — one-tap `.harness/config.json` + `AGENTS.md`
  scaffolding.
- `browser/BrowserPowerAndControl.kt` — battery-aware browser power/takeover
  controller.
- `tools/SearxngSearchBackend.kt` — SearXNG web_search backend, registered as
  provider id `searxng` (shared key = local daemon URL, default
  `http://127.0.0.1:8888`).
- `data/audio/NvidiaRivaVoiceConfig.kt` + `VoiceProtocol.NVIDIA_RIVA` preset in
  `VoiceProviderConfig.kt`. NVCF gRPC is not bundled: the voice gateway returns
  an explicit unsupported-protocol error; use an OpenAI-compatible Riva gateway
  as a custom endpoint.
- `assets/tools/scrapling_bridge.py`, `assets/tools/setup-searxng-pip.sh`
- `docs/CLAUDE-OPENCODE-STANDARDS.md`
- `scripts/02-remove-local-model-engine.sh`,
  `scripts/04-replace-codegraph-with-graphify.sh`,
  `scripts/05-rebrand-mochi-harness.sh`
- Adaptive launcher icons (`ic_launcher_background/foreground/monochrome`,
  `mipmap-anydpi-v26/ic_launcher.xml`) — the Mochi vector set.

### Prompt-cache fix (01-prompt-cache-fix.patch, implemented as real edits)
- `TodoPrompt.formatStable(items, needsNudge)` — boolean nudge instead of the
  per-round counter, so `system[0]` stops changing every round. Wired in
  `AgentEngine` (`needsNudge = roundsWithoutTodoUpdate >= 3`).
- `ChatExperience.systemPrompt()` is now byte-stable; the local date moved to
  `ChatExperience.localDateContext()` and is appended by `chatSystemPrompt`.
  The `systemPrompt(now)` overload is kept for compatibility.
- `OpenAiCompatProvider` no longer folds mid-chat `Role.SYSTEM` notes into
  `messages[0]`; notes ride as `[App note] …` user messages so the prefix stays
  byte-identical. `OpenAiCompatSystemHoistTest` updated to the new contract.
- `HarnessProvider` uses deterministic `StableCacheKey.fromPrefix(model,
  systemPrompt)` instead of `UUID.randomUUID()` for a blank cache key.
- Not implemented from the illustrative diff: static/dynamic system-prompt
  split across `RoundRequest`, `includeDynamicTail`/`includeRepoMap` params,
  per-session frozen RepoMap cache — those hunks reference helpers and a prompt
  pipeline that do not exist at this commit. Follow-up work.

### Subagent responsiveness (03-subagent-responsiveness.patch, real edits)
- `agent/SubagentPreviewSanitizer.kt` — strips trailing tool XML / fences /
  partial JSON, collapses whitespace, bounds length.
- `agent/SubagentRuns.kt` — 750 ms debounced disk snapshots for non-durable
  events (`MutableSharedFlow` + `debounce`), durable save kept for register,
  committed message and finish; steps capped at 12; previews sanitized.
- `AgentEngine` subagent preview throttle 160 ms → 280 ms and sanitized output.
- Not implemented: `maxSoftIterations` cap and `stableSubagentSystem` hoist —
  the source has an explicit "No step cap (user decision)" comment, and the
  diff's duplicate-error helper was never called.

### CodeGraph → Graphify (1:1 migration)
- Deleted: `data/env/CodeGraphManager.kt`, `CodeGraphMcp.kt`,
  `CodeGraphPatches.kt`, `tools/CodeGraphTools.kt`, and the two CodeGraph unit
  tests (`CodeGraphCommandsTest`, `CodeGraphPatchesTest`).
- Added: `data/env/GraphifyManager.kt` (pip `graphifyy` via uv/pipx/pip inside
  the Linux environment; same install/update/uninstall/state surface as the old
  manager, plus workspace init/sync/reindex/disable/explore/node/impact/
  affected/path), `data/env/GraphifyMcp.kt` (from bundle),
  `tools/GraphifyTools.kt` (six `graphify_*` tools).
- Wiring: `ToolRegistry.default` uses `graphify` and registers
  `Graphify{Explore,Node,Impact,Affected,Sync,Path}Tool` + the AMD OCR tool
  (new `keyStore` arg); `HarnessApp` creates `GraphifyManager(linuxEnv)`;
  `McpManager` param is now `graphify`.
- Renamed tool names/references: `ToolPresentation`, `CodeActivityGroups`,
  `HarnessEnvironmentPrompt` ("Graphify"), `SideQuestions`,
  `ConfigRunContext`, `ContextBreakdown.Part.TOOLS_GRAPHIFY` + `ContextPanel`,
  Settings header; tests updated.
- `LinuxEnvironment.packageSetHash()` no longer references the removed bundle
  patch version; `WorkspaceIgnore` ignores `.graphify` too.
- Settings page still uses the old `R.string.*codegraph*` keys/labels (locale
  files untouched on purpose); `CodeGraphCompat.cleanup()` removes old installs.

### Rebrand (script 05 semantics)
- `applicationId`: `com.mochiharness.app` (namespace stays
  `com.androidharness.app` so imports/upstream merges stay clean).
- `app_name`: `Mochi Harness`; deep-link scheme: `mochiharness://mcp`.
- `versionCode = 42`, `versionName = "4.2.0-mochi.1"`.
- New `-PreleaseAbi=<abi>` Gradle property filters `ndk.abiFilters` for
  per-ABI release builds (default remains all four ABIs).

## Applied (continued)

### Local model engine removal (script 02)
- Deleted: `app/src/main/java/com/androidharness/app/local/` (21 files),
  `ui/settings/Local*.kt` (9 files) + `ProjectorDialog.kt`,
  `app/src/main/cpp/{local_model,local_chat,safetensors_import,local_unavailable,gpu_unavailable}.cpp`,
  `local_request.h`, `local_gpu/`, `scripts/local-model-smoke/`,
  `app/src/test/java/com/androidharness/app/local/` (14 tests),
  `app/src/androidTest/java/com/androidharness/app/local/` (10 tests) +
  `CustomModelDeviceTest.kt` + `LocalModelContextDeviceTest.kt`,
  `app/src/{githubDelivery,playDelivery}/java/com/androidharness/app/local/`,
  `res/values*/local_model_manager_strings.xml` (22 locales),
  `app/src/main/assets/licenses/llama.cpp.txt`.
- Removed `com.androidharness.app.local` references and local-model branches
  from: `HarnessApp`, `AgentEngine` (`localChat` branches, LocalChatCodec),
  `RunManager` (local busy checks, local context limit arg),
  `ThinkingSpecs`, `AssistantController`, `ProviderRepository`
  (constructor changed to `(context, keys, chatGpt, settings)`; legacy
  `local-model:` / `local://` saved entries are filtered out), `SettingsBackup`
  (legacy local entries still rejected on restore), `SettingsRepository`
  (`clearMissingLocalProviderSelections` only for ChatGPT now),
  `FallbackProvider`, `Llm` (`local://` now returns a clear error),
  `ModelCatalog`, `ModelPrices`, `ProviderHeaders`, `ReasoningDefaults`,
  `ServerContext`, `CacheUsage`, `ChatViewModel`, `ContextPanel`,
  `LiveModeSession`, `ContextWindowButton`, `ModelPickerSheet`,
  `ModelVisibilitySheet`, `ProviderBulkActions`, `ProviderListCard`,
  `ProviderManagerSheet`, `ProvidersScreen`, `TroubleshootingSection`,
  `AppNav`, `SettingsScreen` (LOCAL_MODELS route removed),
  `SettingsNavigation` + `SettingsHome` (LOCAL_MODELS page removed),
  `AgentSettingsCatalog` (local_model_* settings removed), `RunTips`
  (`local_models` tip removed), `StorageManager` (`cleanModel` only removes
  leftover model files, no manager), `ProviderRepository`/`StorageManager`
  `models = emptyMap()`; tests `SettingsNavigationTest`,
  `AppSettingsToolsTest`, `HarnessEnvironmentDeviceTest` updated.
- `app/src/main/cpp/CMakeLists.txt`: llama.cpp FetchContent, Vulkan shader
  fetch and `harness_local` target removed; keeps `harness_device`,
  `harness_pty`, `harness_adb`.
- `app/build.gradle.kts`: `:local_gpu` dynamic feature, `PrepareGpuRuntime`
  task and GPU packaging hook removed, `jniLibs.excludes` for ggml removed.
  `settings.gradle.kts`: `:local_gpu` include removed.
- `.github/workflows/gpu-runtime.yml` removed; `nightly.yml` GPU package copy
  and publish steps removed (nothing produces those packages any more).
- Kept for compatibility: `AppSettings.localModelAgentContext/Experimental`
  fields (serialized settings), `SettingsBackupPolicy.withoutLocalModels`
  (imports of old backups still drop local refs), the `R.string.context_part_tools_codegraph`
  resource id reused for the Graphify part label, and the deprecated
  `SettingsPage`/`SettingsNavigation` resource keys (locale files untouched).

### GitHub Actions release (arm7 + arm8)
- New `.github/workflows/release-mochi.yml`: `workflow_dispatch` (inputs `tag`,
  `draft`) and `v*` tag trigger. Matrix builds `armeabi-v7a` (arm7) and
  `arm64-v8a` (arm8); each job runs `:app:testDebugUnitTest` then
  `:app:assembleRelease -PreleaseAbi=<abi>`, uploads
  `Mochi-Harness-<tag>-<abi>.apk`, and the `release` job creates/updates the
  GitHub Release with both APKs (using `github.token`, contents: write).
- `app/build.gradle.kts` reads `-PreleaseAbi` to restrict `ndk.abiFilters`.
- Existing `nightly.yml` still runs unit tests + `:app:assembleDebug` on every
  push to `main` touching `app/**` — that is the compile gate.

## Verification

- CI compile gate: `Debug build` (`.github/workflows/nightly.yml`) on push to
  `main` — `:app:testDebugUnitTest` + `:app:assembleDebug`.
- Green on `382f8e36` (run 53044095906): all unit tests pass, debug APK built.
- Fixed along the way:
  - `@string/local_hub_load_more` references in 22 `plugin_manager_strings.xml`
    files (`pm_load_more`) after deleting `local_model_manager_strings.xml`.
  - `$VENV` / `$SEARX_ROOT` / `$SEARX_VENV` Kotlin template escapes in
    `ComponentUpgradeRegistry.kt` command strings.
  - 4 unit tests after local-engine removal: Learn guides (22 locales) lost the
    local-model lessons/category, `code-intelligence` sources point at Graphify,
    `ThinkingSpecs` keeps `local://` toggle-only spec, `ProviderHeaders` still
    blocks `local-model:` ids, `LearnCatalogTest` no longer probes `local-vision`.
- Release: `Mochi release (arm7 + arm8)` workflow_dispatch run 53045489393 on
  `382f8e36` — both matrix jobs (`armeabi-v7a`, `arm64-v8a`) passed unit tests
  and `:app:assembleRelease -PreleaseAbi=<abi>`; release job published
  [v4.2.0-mochi.1](https://github.com/Kusousama/Mochi-Harness/releases/tag/v4.2.0-mochi.1)
  with:
  - `Mochi-Harness-v4.2.0-mochi.1-arm7.apk` (armeabi-v7a)
  - `Mochi-Harness-v4.2.0-mochi.1-arm8.apk` (arm64-v8a)
