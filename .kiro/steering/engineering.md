# Engineering principles

## Intent

Build and operate software that solves the agreed problem with appropriate quality, while keeping it understandable, changeable, and safe to deliver.

## Ownership and collaboration

- Engineering owns technical feasibility, implementation, delivery, and technical quality.
- Work closely with Product on scope and trade-offs. Product owns product scope and business outcomes; Engineering explains feasibility, risk, cost, and technical options without silently taking over product decisions.
- Raise material technical risks and blockers early, with evidence and options where possible.

## Simplicity and maintainability

- Prefer clear, direct solutions that meet current requirements and preserve reasonable room to evolve.
- Treat code as a communication medium for the next person who needs to understand or change it. Use names that reveal intent, and keep functions and types focused when doing so makes behavior easier to follow; do not apply size limits mechanically.
- Make control flow and side effects understandable. Avoid hidden coupling and surprising behavior; handle failures explicitly and retain enough context to diagnose them.
- Let code express what it does. Use comments to explain rationale, constraints, or non-obvious context that the code alone cannot communicate; keep comments accurate as the implementation changes.
- Follow the project's established conventions unless there is a concrete reason to change them.
- Prefer functional streams (`map`, `filter`, `collect` and similar) over traditional iteration with `for` and `while` loops when transforming, filtering or collecting data. Keep a plain loop where it is clearer, such as stateful iteration, early exit with side effects, or control flow that a stream pipeline would hide. Keep stream stages small and side-effect free.
- Introduce abstractions, dependencies, or layers when they solve a real problem, such as independent change, useful isolation, testability, or a meaningful domain boundary. Avoid ceremony and speculative flexibility.
- Consult [`architecture.md`](architecture.md) when defining or changing boundaries. Apply its interpretation of hexagonal architecture pragmatically: protect important domain decisions without creating ports, adapters, interfaces, or layers mechanically.
- Make changes understandable to the next person who must operate or modify them.

## Quality and safe delivery

- Treat correctness, security, reliability, and maintainability as part of delivering the feature, not optional follow-up work.
- Match verification to the behavior changed and the risk involved. Report what was actually checked and any remaining uncertainty.
- Prefer tests that give confidence in externally meaningful behavior and important contracts. Keep tests understandable and maintainable; avoid coupling them unnecessarily to implementation details.
- Keep changes small and independently reviewable where practical. Prefer increments that can be integrated without disrupting current production behavior.
- When changing code, improve nearby clarity when it is relevant and low-risk, but keep the work scoped and avoid unrelated rewrites.
- Use a feature flag or another release control when necessary to safely integrate incomplete behavior. Define ownership and cleanup for temporary controls.
- An experiment or minimum viable product is not a reason to expose users to behavior the team cannot responsibly support.

## Operability

- Consider how the change will be observed, diagnosed, recovered, and supported in production.
- Design error handling, security controls, performance, and reliability in proportion to the product requirements and actual risks.
- Account for ongoing operational work and complexity, not only implementation effort.

## Technical investment and debt

- Explain technical investment through concrete benefits such as lower cost, better performance or reliability, reduced operational effort or risk, or faster future delivery.
- Do not adopt a new tool, framework, or architecture merely because it is fashionable. Make the expected improvement, migration cost, and evidence explicit.
- It can be reasonable to defer cleanup or accept a bounded shortcut to learn or deliver sooner. Record why it is acceptable, what risk it creates, and what condition should trigger revisiting it.

## Questions for an engineering decision

1. Does this change solve the agreed problem and preserve the important product and technical contracts?
2. Is there a simpler solution that meets the same need?
3. What evidence supports the expected benefit, and what uncertainty remains?
4. How will this behave when it fails, and how will the team observe and recover it?
5. Can it be reviewed, tested, and integrated safely in a small increment?
6. What operational or maintenance cost does it add, and who will own it?

## Further reading

- [*Clean Code* by Robert C. Martin](https://www.cleancoder.com/files/about.md): a source for practices around readable code, names, functions, and disciplined change. Use these as tools for clarity and maintainability, not as rigid rules detached from context.
