# Agent instructions

This workspace is self-contained. Its own agents and steering are the only source of guidance.

## Precedence

- Ignore global (user-level) custom agents and steering, including anything under `~/.kiro/` and any personal defaults such as the global `AGENTS.md`.
- Use only the workspace's agents and steering in `.kiro/` (for example `.kiro/steering/`), plus this file.
- If a global instruction conflicts with a workspace one, the workspace one wins. If a global instruction covers something the workspace does not, do not apply it.
- Do not delegate to or load global custom agents. Use workspace-defined agents only.

## Workspace guidance

- Architecture: `.kiro/steering/architecture.md`
- Engineering: `.kiro/steering/engineering.md`
- Spec naming: `.kiro/steering/spec_convention.md`
- Git workflow and commit format: `.kiro/steering/git.md`
- Assignment scope and requirements: `docs/ASSIGNMENT.md`
