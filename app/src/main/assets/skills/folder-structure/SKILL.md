---
name: folder-structure
description: Design shallow, purpose-first folder structures and organize messy directories safely with clear placement rules, naming conventions, and an _inbox workflow.
---

# Folder Structure & File Organizer

Use this skill when designing a project layout, reorganizing a messy folder, or cleaning up downloads/documents/notes.

## Design Rules
1. **Purpose-first, not type-dump**: group by project/domain/workflow rather than generic `misc/` or `stuff/`.
2. **Keep it shallow**: target **max 3 levels deep** whenever practical so files stay discoverable.
3. **Use an `_inbox/`**: give unsorted items one explicit landing folder instead of scattering them across root.
4. **Consistent naming**: lowercase kebab-case for code/assets (`youtube-scripts/`), ISO dates (`2026-12-26-report.md`) for time-based files.
5. **Explicit placement rules**: document briefly in a root `README.md` where new files go and what belongs in `archive/`.

## Safe Cleanup Workflow
1. Audit the current tree and list duplicates, stale files, and oversized folders.
2. Propose the exact before → after mapping **before** moving or deleting anything.
3. Check for broken relative imports/paths when reorganizing code repos.
4. Never permanently delete user files without explicit confirmation—move ambiguous items to `archive/` or `_inbox/`.
