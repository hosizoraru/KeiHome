---
trigger: always_on
description: Antigravity-specific workflow, 1x subagent quota hygiene, and local skill routing for KeiHome.
---

# Antigravity Workflow Rules

- **1x Subagent Hygiene**: For parallel code, log, or document audits, use built-in `research` (or `browser` / `self`) subagents only. Do not call `define_subagent` or plugin-defined custom agents unless the user explicitly asks for them.
- **Visual & Screenshot Hygiene**: Before reading newly captured local screenshots via `read_file`, check if `image-prep` applies so large captures are compressed to `/tmp/image-prep-cache/` without re-reading user-attached images.
- **Multi-Angle Review**: When asked for a multi-perspective or Goldfish review, use the `goldfish-review` skill (built-in `research` lenses) rather than custom agents.
- **Visual & Icon Generation**: Do not hand-code complex multi-path Vector/Canvas illustrations from scratch; use built-in `image-generator` (Gemini) by default, or `magpie-image` (GPT Image) for transparent PNGs/precise layouts, and follow `agy-image-assets` to convert flat Android icons into SVG/`VectorDrawable` (or keep WebP/PNG for complex glass/raster effects).
- **Concise Verification**: Prefer `python3 scripts/checks.py` for focused verification and keep `read_file` calls ranged to relevant lines after locating symbols with `grep`.
