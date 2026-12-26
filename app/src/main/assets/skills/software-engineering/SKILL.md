---
name: software-engineering
description: Plan changes carefully, map file boundaries, debug systematically, write focused tests, and review code before shipping software engineering tasks.
---

# Software Engineering

Use this skill for feature implementation, refactoring, bug fixing, debugging, and code reviews.

## Before Editing
1. Inspect the existing repository conventions, naming, architecture, and tests first.
2. Write a short implementation plan mapping **which files change** and **each file's single responsibility**.
3. Prefer the smallest cohesive change that solves the problem without speculative abstractions.

## Debugging Workflow
1. Reproduce the failure reliably and read the exact error/stack trace.
2. Form a testable hypothesis from evidence before changing code.
3. Isolate the root cause rather than silencing symptoms with broad try/catch blocks.
4. Verify the fix with the failing test or reproduction steps.

## Implementation & Review Checklist
- Keep functions small, clear, and consistent with surrounding code style.
- Validate inputs at boundaries and surface actionable errors.
- Avoid unrelated edits, dead code, or hardcoded secrets.
- Write or run targeted unit/build checks for every behavior changed.
- Summarize what changed, what was verified, and any remaining risks or follow-ups.
