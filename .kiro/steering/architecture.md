# Architecture principles

## Intent

Make architectural decisions that address real needs and keep the system easy to understand and change.

## Criteria

- Use the implementation rules in [Applying Hexagonal Architecture](#applying-hexagonal-architecture) for applications that follow this architecture.
- Keep important business policy independent of low-level details such as frameworks, databases, and delivery mechanisms when that independence has practical value. Dependencies should point toward the policy they support, rather than forcing policy to depend on replaceable details.
- Organize boundaries around responsibilities and reasons for change. Use layers or components where they clarify ownership or contain change; do not reproduce a prescribed shape mechanically.
- Prefer the simplest solution that preserves important boundaries and allows reasonable evolution.
- Justify important decisions with requirements, constraints, and observable costs.

## Applying Hexagonal Architecture

When an application uses this architecture, keep a clear separation between `domain` and `infrastructure` packages (or the language's equivalent module structure):

- `domain` contains business rules and the interfaces (ports) those rules need to interact with capabilities outside the domain. Keep these interfaces expressed in domain terms, without technology-specific types or dependencies.
- `infrastructure` contains technology-specific implementations of those interfaces, such as REST clients, database access, framework integrations, and caching. Infrastructure code may depend on the domain; domain code must not depend on infrastructure.
- Define a port as an interface in the language's idiom: for example, a Java interface, a Python `Protocol` or abstract base class, or a TypeScript interface/type. The mechanism may differ by language, but the dependency boundary remains explicit.
- Code in the domain should depend on the port, not on a concrete infrastructure implementation. Wire concrete implementations at the application's composition point.
- Use a port for a dependency that crosses the domain/infrastructure boundary. Do not add ports for internal domain collaborations or create interfaces that have no meaningful boundary or substitution purpose.
- Add functionality around a port implementation with decorators when that keeps the behavior composable and the underlying adapter focused. A decorator implements the same port and wraps another implementation of that port. For example, `WhateverCachedRepository` implements `WhateverRepository` and wraps a `WhateverRepository` supplied by `WhateverRestClient`; the domain receives the cached decorator through the `WhateverRepository` port. Keep caching policy, keying, expiry, invalidation, and failure behavior explicit and appropriate to the contract.

This is a concrete application of the principles above, not a requirement to add more packages, layers, or patterns than the system needs.

## Questions for a decision

1. What concrete need does this structure address?
2. Which business or technology decision may change independently?
3. What cost does it add to reading, changing, testing, and operating the system?
4. Is there a more direct option that preserves the necessary boundary?

## Conscious exceptions

It can be reasonable to accept a temporarily less polished solution during an experiment. Record the reason, scope, and condition that would justify revisiting it.

## Further reading

- [*Clean Architecture* by Robert C. Martin](https://www.pearson.com/en-us/subject-catalog/p/clean-architecture-a-craftsmans-guide-to-software-structure-and-design/P200000009528/9780134494326): a source for ideas about protecting policy and directing dependencies. Apply those ideas in light of the criteria above, not as a requirement to reproduce a particular diagram or set of layers.
