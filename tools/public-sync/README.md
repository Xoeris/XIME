# XIME Open public-sync (ADR-003)

Produces a clean, allowlisted snapshot of XIME for the public **XIME Open** variant (`Xoeris/XIME-Open`).

- `allowlist.txt` — paths copied from private XIME (everything else stays private by default).
- `forbidden.txt` — strings that must never appear in the public snapshot.
- `sync.sh [output_dir]` — copies allowlisted paths to `output_dir` (default `/tmp/xime-open`), strips `.git`/`bin`/`obj`/`build`, and runs size, forbidden-string, secret, and ADR-001 checks. Exits non-zero on any hit. Never modifies the private tree and never pushes.
