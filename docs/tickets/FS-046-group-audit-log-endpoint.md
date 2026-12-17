# FS-046: Group audit log endpoint (invite history first)

**Type:** feature · **Scope:** audit · **Branch:** `feature/FS-046-group-audit-log-endpoint` (from `develop`)

## Context

FS-045 removes dead invites from `GET /invites`, following Discord: the invite list shows only live
links, and the history lives in the audit log. FairShare already writes that history
(`INVITE_CREATED` and `INVITE_DEACTIVATED`, with before/after snapshots that include `code`, `duration`
and `expiresAt`), but there's no endpoint to read it. The `audit` module has only domain, repository and
service packages.

Build a general group audit endpoint, not one just for invites. The planned audit log UI
(with the `diffSnapshots` / `diffAuditLog` helpers) needs the same endpoint.

## API

```
GET /api/v1/groups/{groupId}/audit-logs?resourceType=INVITE&page=0&size=20
```

- `resourceType`: optional, one of `AuditResourceType`. If it's omitted, return all of the group's entries.
- Paginated with Spring `Pageable`, newest first by default (`timestamp DESC`).
- Response: `Page<AuditLogDTO>`

```kotlin
data class AuditLogDTO(
    val id: UUID,
    val timestamp: Instant,
    val action: AuditAction,
    val resourceType: AuditResourceType,
    val resourceId: UUID,
    val actor: UserSummaryDTO,
    val before: Map<String, Any>?,
    val after: Map<String, Any>?,
)
```

Don't expose `ipAddress`.

## Access: admin only

`INVITE_CREATED` snapshots contain the **raw code of links that may still be live**. If ordinary
members could read the audit log, they could get working invite links and get around the
admin-only rule for managing invites. So for v1 the whole endpoint is admin only. Opening some
resource types (expenses, settlements) to all members is a separate, later decision.

Use the same Fetch-Then-Guard admin check that `GroupInviteService` uses. Look for an existing shared
helper before writing another copy. If none exists, extracting one is in scope, as long as it doesn't
create a circular dependency between `audit` and `groups`.

## Implementation notes

1. New `audit/controller/AuditLogController` and `audit/dto/AuditLogDTOs.kt`. Follow the existing
   feature-based package layout.
2. Repository: derived queries
   `findAllByGroupId(groupId, pageable)` and
   `findAllByGroupIdAndResourceType(groupId, resourceType, pageable)`.
   The existing `idx_audit_logs_group_id_timestamp (group_id, timestamp DESC)` covers both.
   **No migration.**
3. Use `PageableSanitizer` to allow sorting on `timestamp` only. Cap `size` at 100.
4. Load actors in **one batch** (collect the `actorId`s, one query, build a map). Don't look up the
   user separately for each row.
5. The table is partitioned by `timestamp` and has no primary key (V8). Reads are fine. Don't add
   anything that writes to or updates `audit_logs`.
6. Add a read method to `AuditLogService`; keep `log(...)` unchanged.

## Tests

Integration tests extending `BaseIntegrationTest`:

- [ ] An admin gets only their own group's entries, newest first.
- [ ] `resourceType=INVITE` returns only invite entries. Activating then deactivating an invite gives
      `INVITE_DEACTIVATED` then `INVITE_CREATED`, in that order.
- [ ] A non-admin member is rejected with the existing authorization error. So is a non-member.
- [ ] Entries from another group never show up.
- [ ] Sorting on any field other than `timestamp` is rejected or ignored, consistent with
      `PageableSanitizer` behaviour elsewhere.
- [ ] Actors are loaded in one query (assert using Hibernate statistics, or check the SQL log by hand
      and note it in the PR).

## Done when

- [ ] `./gradlew ktlintCheck test` passes.
- [ ] The README "Domain Modules & API Overview" table has an Audit row for the new endpoint.
- [ ] Commit follows `.github/git-commit-instructions.md`, e.g.
      `feat(audit): add group audit log endpoint`, with `Refs: FS-046` in the footer.
- [ ] PR opened against `develop`.

## Out of scope

- Recording which invite a member joined through. `MEMBER_JOINED` currently doesn't record the
  invite. Worth a follow-up ticket if the UI should show "joined via link X".
- Opening the audit log to non-admin members.
- Applying the diff helpers on the server. The client already has `diffAuditLog`.

## Related

FS-045 (invite list returns only live invites). Merge FS-045 first.
