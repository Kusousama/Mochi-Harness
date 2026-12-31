# AndroidHarness Upgrade Standards (Claude Code + OpenCode)

1. **Frozen Instruction Hierarchy**: Load global -> repo root -> subdirectory `AGENTS.md` (or `CLAUDE.md`) once at session start inside `system[0]`. Keep volatile runtime metadata (dates, todo counts, memory lookups) out of `system[0]`.
2. **Isolated Subagent Transcripts**: Subscribe `SubagentScreen` to a per-run scoped `Flow<List<SubagentEvent>>` instead of scanning parent `messages`. Debounce disk snapshots (~750ms) and sanitize streaming previews on word boundaries.
3. **Turn Checkpoints & Revert**: Store lightweight file-state snapshots before each mutating tool batch so users can undo/redo a single agent turn.
4. **Scoped Permission Rules**: Replace binary trust toggles with `allow / ask / deny` glob patterns in `.harness/config.json`.
5. **Loop & Stall Breakers**: Replace unbounded `while (true)` loops with a soft iteration cap and duplicate-error detection (3 identical failing calls triggers recovery).
6. **Deterministic Context Hooks**: Run RTK on shell output and Headroom SmartCrusher (with reversible CCR keys) on bulky JSON/logs as post-tool hooks alongside existing `CavemanPolicy.kt`. (Ponytail stays an optional plugin.)
7. **To Be Added Later**: Dedicated function-calling / tool-calling model support may be added in a future release using the same validation and `ToolKeyResolver` setup.
