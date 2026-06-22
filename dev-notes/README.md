# Dev Notes

Raw artifacts from the AI-assisted development process, kept per the assignment's "include all
raw files used during development" requirement.

- `development-plan.md` — the HLD/LLD development plan (entities, API contracts, sequence
  diagrams, design-pattern rationale) discussed and approved with Claude Code before any code
  was written. See `../DECISIONS.md` for the living decisions log derived from it.
- `session-transcript.jsonl` — the raw Claude Code conversation transcript for this build.
  Present locally but **gitignored**, not pushed: it contains the developer's email address and
  local machine paths picked up from session context, and hasn't been reviewed/redacted for
  sharing. Kept on disk for manual review; push it (or a redacted copy) only after checking it.
