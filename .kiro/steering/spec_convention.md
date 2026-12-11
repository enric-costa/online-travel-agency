# Spec Naming Convention

Specs in this project use an incremental, zero-padded numeric prefix followed by a short descriptive name.

## Format

`NNN_short_name`

- `NNN` is a three-digit, zero-padded sequence number starting at `000`.
- `short_name` is lowercase, with words separated by underscores.

## Examples

- `000_project_setup`
- `001_search_api`
- `002_booking_flow`

## Rules

- Numbers are assigned in creation order and increase by one each time.
- Never reuse or renumber an existing spec number, even if a spec is abandoned.
- The next spec takes the highest existing number plus one.
- Keep the name short and descriptive of the outcome, not the implementation.
- Create each spec in `.kiro/specs/NNN_short_name/`.
