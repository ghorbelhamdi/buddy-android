---
name: skill-creator
description: Design, write, edit, and validate custom Agent Skills (SKILL.md folders) with clear triggers, concise instructions, and reusable helper structure.
---

# Skill Creator & Editor

Use this skill whenever the user wants to create, edit, review, or improve an Agent Skill in `SKILL.md` format.

## Directory Layout
Keep every skill self-contained in `~/.agents/skills/<slug>/`:
- `SKILL.md` — required metadata and core workflow instructions
- `scripts/` — optional executable helpers instead of long inline code
- `references/` — optional detailed docs loaded only when needed
- `assets/` — optional templates or sample files

## Frontmatter Rules
Always start `SKILL.md` with valid YAML frontmatter:
```yaml
---
name: lowercase-hyphen-slug
description: Clear summary of what this skill does and WHEN the agent should use it.
---
```
- `name`: lowercase letters, digits, and hyphens only (max 64 chars).
- `description`: action-oriented and trigger-specific; agents read this first to decide whether to load the skill.

## Writing Effective Instructions
1. Keep the body concise, scannable, and imperative (do X, verify Y, avoid Z).
2. State exact inputs, steps, output format, and common failure modes.
3. Prefer concrete checklists and small examples over abstract advice.
4. Put bulky reference tables into `references/` and mention when to read them.
5. Never hardcode API keys, personal tokens, or machine-specific secrets.

## Validation Checklist
- Frontmatter parses cleanly with both `name` and `description`.
- Folder name matches `name`.
- Instructions are testable on a realistic prompt.
- No redundant filler or conflicting rules.
