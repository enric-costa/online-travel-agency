# AI Workflow Log

This file records how AI tools were used on this project. It is written as the work happens, one entry per spec, and not reconstructed at the end. Adding an entry is part of the definition of done of every spec.

## Entry format

Copy the template below to the end of this file and fill every field. Use the spec folder name as the title.

```markdown
## Entry NNN: short_name

### Spec
The spec folder (`.kiro/specs/NNN_short_name/`) and a one-line summary of its outcome.

### Prompts used
The prompts that drove the work, in order. Quote short prompts. For long prompts, summarise them and link to the file that holds them.

### Agents and steering involved
The agents, sub-agents and steering files that took part (for example `.kiro/steering/architecture.md`), and what each contributed.

### What the AI got wrong and how it was corrected
Each mistake, hallucination or unwanted deviation, how it was noticed, and how it was fixed. Write "Nothing found" only if the output was actually checked.

### How the output was verified
The checks that were actually run (tests, builds, smoke checks, link checks, manual review) and their results. State what was not verified.
```

## Entries

## Entry 000: project_foundation

### Spec
`.kiro/specs/000_project_foundation/`. Documentation (vision, ADRs, report skeleton, AI log format), a Spring Boot backend with `GET /api/health`, a Vite React frontend with a health page, and a Docker Compose stack, with no business logic.

### Prompts used
- Spec creation: a prompt asking for the spec of the project foundation, based on `docs/ASSIGNMENT.md`, `docs/INITIAL_PROMPT.md` and `ROADMAP.md`. It went through the requirements, design and tasks documents, which were reviewed and adjusted before execution.
- Execution: an orchestrated "run all tasks" prompt on spec 000. The orchestrator dispatched one `spec-task-execution` sub-agent per task (or wave of tasks) following the task dependency graph in `tasks.md`.
- Task 8.1 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: domain and infrastructure split, used for the `com.ota.domain` and `com.ota.infrastructure.web` layout and the ArchUnit rule.
- `.kiro/steering/engineering.md`: simplicity, small increments and verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `000`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Frontend healthcheck used `localhost`. Inside the container it resolved to IPv6 and the check failed, so the frontend stayed unhealthy. It was noticed when compose reported the container as not healthy. Fixed by using `127.0.0.1`.
- The ADR template contained a placeholder link that did not resolve. It was caught by the markdown link check (task 7.3) and fixed.
- The ArchUnit package-exists test relied on `package-info.java`, but no `package-info.class` is generated for an annotation-free package-info. The test now checks that the source file exists.
- The command to stop the backend container in task 7.2 was blocked until the user allowed it. It was run after approval, and the stack was restored afterwards.
- No browser was available, so the unavailable state of the page could not be opened visually. It was verified through the proxied `/api/health` returning 502 with the backend stopped, and through the component tests for the unavailable state.

### How the output was verified
- `mvn test` in `backend/`: 6 tests passed (context, health 200 and `UP`, wrong method 405, architecture rules).
- `npm test` in `frontend/`: 6 tests passed (loading, healthy and the unavailable cases).
- `npm run build` in `frontend/`: succeeded.
- `docker compose up --build`: both containers reached healthy.
- `curl` on the backend health URL and on the proxied frontend health URL returned `{"status":"UP"}`. With the backend stopped, the proxied URL returned 502.
- Markdown link check across the documents: all links resolve after the template fix.
- Manual review of the documents against the requirements: no persistence or cache technology chosen, no business logic or mock provider.
- Not verified: the page rendered in a real browser, since none was available. The final re-run of tests and smoke check is task 8.2.
