package com.devspace.fairshareapi.comments

import com.devspace.fairshareapi.expenses.objections.ObjectionTestBase
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.MemberStatus
import org.springframework.http.HttpMethod
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Requests about comments. [on] is the path of an expense or a payment in its group, from [expense] or [payment]. */
abstract class CommentTestBase : ObjectionTestBase() {
    protected fun expense(id: UUID) = "expenses/$id"

    protected fun payment(id: UUID) = "settlements/$id"

    protected fun Group.comment(
        by: TestUser,
        on: String,
        text: String,
        key: UUID? = null,
    ) = send(HttpMethod.POST, by, "/groups/$id/$on/comments", JsonMapper().writeValueAsString(mapOf("text" to text)), key)

    protected fun Group.said(
        by: TestUser,
        on: String,
        text: String,
    ): UUID = UUID.fromString(comment(by, on, text).ok().json.read("$.id"))

    protected fun Group.comments(
        by: TestUser,
        on: String,
        query: String = "",
    ) = send(HttpMethod.GET, by, "/groups/$id/$on/comments$query")

    protected fun Group.deleteComment(
        by: TestUser,
        on: String,
        comment: UUID,
    ) = send(HttpMethod.DELETE, by, "/groups/$id/$on/comments/$comment")

    protected fun Group.archive() = jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", id)

    protected fun Group.setStatus(
        person: TestUser,
        status: MemberStatus,
    ) = jdbcTemplate.update("UPDATE group_members SET status = ? WHERE group_id = ? AND user_id = ?", status.name, id, person.id)

    /** The tables that hold [text] in any column. */
    protected fun tablesWith(text: String): List<String> =
        jdbcTemplate
            .queryForList("SELECT tablename FROM pg_tables WHERE schemaname = 'public'", String::class.java)
            .filterNotNull()
            .filter {
                jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM \"$it\" t WHERE position(? IN t::text) > 0)",
                    Boolean::class.java,
                    text,
                )!!
            }
}
