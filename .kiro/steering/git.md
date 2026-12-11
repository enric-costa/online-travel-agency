# Git workflow

## Branching

- In this project we work directly on `main`.
- Do not create branches unless the user explicitly asks for one.
- Do not open pull requests, and do not push unless the user asks.

## Commit messages

- Format: `NNN whatever commit message`, where `NNN` is the three-digit number of the spec the change belongs to (see `spec_convention.md` and `ROADMAP.md`).
- Example: `000 add backend health endpoint and package layout`.
- Use the spec number of the work being committed. Keep the message short, in the imperative, and describe what changed.
- If a change does not belong to any spec (for example a roadmap or steering edit), ask the user which prefix to use. Do not invent one.

## Safety

- Only create commits when the user explicitly asks.
- Stage specific files by name rather than `git add .` or `git add -A`.
- Do not use destructive commands (force push, `reset --hard`, `clean -f`, `branch -D`) unless the user explicitly asks.
- Do not skip hooks (`--no-verify`) unless the user explicitly asks.
