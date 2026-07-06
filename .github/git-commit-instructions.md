## Conventional Commits

Format: `<type>(<scope>): <subject>`

- **Types:** `feat`, `fix`, `refactor`, `perf`, `docs`, `test`, `build`, `chore`, `style`, `revert`
- **Scope:** Optional for global changes, mandatory for domain changes. Must be lowercase.
  - Allowed: `audit`, `users`, `groups`, `expenses`, `currencies`, `settlements`, `notifications`, `shared`, `storage`, `config`, `db`, `security`, `infra`, `ci`.
- **Header Line:** The entire first line (type + scope + subject) must be <= 72 characters.
- **Subject:** Imperative tone ("add", not "adds" or "added"), lowercase start, no trailing period.
- **Restrictions:** No emojis, no "wip", no vague descriptions. No ticket IDs in the subject line (place them in the footer if necessary).
- **Body:** Use a body only when the change is non-obvious. Wrap at 72 characters. Prefer bullet points for multiple items.

### Breaking Changes
Indicate breaking changes by adding a `!` immediately before the colon, AND appending a footer:
Format: `<type>(<scope>)!: <subject>`
Footer: `BREAKING CHANGE: <explanation>`

### Examples
feat(expenses): add exact split validation
fix(settlements): prevent double confirmation
refactor(balances): extract debt simplifier service
docs(core): document local setup
chore: bump kotlin to 1.9.20
