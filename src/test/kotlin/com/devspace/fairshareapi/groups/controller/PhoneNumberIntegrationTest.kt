package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** A phone number is seen only by the active members of a group in which its owner shows it, and only in its list of members. */
@ExtendWith(OutputCaptureExtension::class)
class PhoneNumberIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    // Ama is the group's admin, and Kofi, whose number this is about, and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi, yaw)
    }

    // On the account

    @Test
    fun `a number is kept without spaces and hyphens, and is null until there is one`() {
        assertThat(account(kofi).read<Any?>("$.phoneNumber")).isNull()

        setNumber(kofi, " +233 24-123 4567 ").andExpect {
            status { isOk() }
            jsonPath("$.phoneNumber") { value(NUMBER) }
            jsonPath("$.phoneNumberShownIn.length()") { value(0) }
        }
        assertThat(account(kofi).read<String>("$.phoneNumber")).isEqualTo(NUMBER)
    }

    @ParameterizedTest
    @ValueSource(strings = ["+1234567", "+123456789012345"])
    fun `7 to 15 digits are a number`(number: String) {
        setNumber(kofi, number).andExpect {
            status { isOk() }
            jsonPath("$.phoneNumber") { value(number) }
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "0241234567", "233241234567", "00233241234567", "+0241234567", "+123456", "+1234567890123456", "+23324123456x",
            "+233(24)1234567", "+233.24.123.4567", "+", "-", " - ", "++233241234567", "+233241234567\\n", "+٢٣٣٢٤١٢٣٤٥٦٧",
        ],
    )
    fun `anything else is refused, and the error doesn't repeat it`(number: String) {
        setNumber(kofi, NUMBER)

        val answer =
            setNumber(kofi, number)
                .andExpect {
                    status { isBadRequest() }
                    jsonPath("$.error.code") { value("VALIDATION_ERROR") }
                    jsonPath("$.error.details[0].field") { value("phoneNumber") }
                }.andReturn()
                .response.contentAsString

        if (number.length > 6) assertThat(answer).doesNotContain(number)
        assertThat(account(kofi).read<String>("$.phoneNumber")).isEqualTo(NUMBER)
    }

    @Test
    fun `leaving it out or sending null changes nothing, and an empty text removes it`() {
        setNumber(kofi, NUMBER)

        listOf("""{"displayName": "Kofi A"}""", """{"phoneNumber": null}""", """{"displayName": "Kofi B", "phoneNumber": null}""").forEach {
            patchAccount(kofi, it).andExpect {
                status { isOk() }
                jsonPath("$.phoneNumber") { value(NUMBER) }
            }
        }

        listOf("", "  ").forEach {
            setNumber(kofi, NUMBER)
            setNumber(kofi, it).andExpect { status { isOk() } }
            assertThat(account(kofi).read<Any?>("$.phoneNumber")).isNull()
        }
    }

    // In a group

    @Test
    fun `it is hidden at first, from admins too, and nothing says there is one`() {
        val without = entry(group, seenBy = ama, of = kofi)
        setNumber(kofi, NUMBER)

        listOf(ama, yaw).forEach { assertThat(entry(group, seenBy = it, of = kofi)).isEqualTo(without) }
        assertThat(without).containsEntry("phoneNumber", null).containsEntry("phoneNumberShown", null)
        assertThat(entry(group, seenBy = kofi, of = kofi)).containsEntry("phoneNumber", null).containsEntry("phoneNumberShown", false)
    }

    @Test
    fun `showing it is per group, and only the person is told that it is shown`() {
        val other = createGroup(ama, kofi)
        setNumber(kofi, NUMBER)

        show(kofi, group).andExpect { status { isNoContent() } }

        listOf(ama, yaw).forEach {
            assertThat(entry(group, seenBy = it, of = kofi)).containsEntry("phoneNumber", NUMBER).containsEntry("phoneNumberShown", null)
        }
        assertThat(entry(group, seenBy = kofi, of = kofi)).containsEntry("phoneNumber", NUMBER).containsEntry("phoneNumberShown", true)
        assertThat(entry(other, seenBy = ama, of = kofi)).containsEntry("phoneNumber", null)
        assertThat(shownIn(kofi)).containsExactly(group.id.toString() to group.name)

        hide(kofi, group).andExpect { status { isNoContent() } }

        assertThat(entry(group, seenBy = ama, of = kofi)).containsEntry("phoneNumber", null)
        assertThat(shownIn(kofi)).isEmpty()
    }

    @Test
    fun `it can't be shown without a number`() {
        show(kofi, group).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("PHONE_NUMBER_REQUIRED") }
        }
        // Hiding asks for nothing
        hide(kofi, group).andExpect { status { isNoContent() } }
        put(kofi, group, "{}").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `nobody can show or hide someone else's, and only active members have a choice`() {
        setNumber(kofi, NUMBER)
        setNumber(ama, "+4915112345678")
        show(ama, group).andExpect { status { isNoContent() } }
        assertThat(entry(group, seenBy = ama, of = kofi)).containsEntry("phoneNumber", null)
        // The path has no place for another person
        mockMvc
            .put("/api/v1/groups/${group.id}/members/${kofi.id}/phone-number") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"shown": true}"""
            }.andExpect { status { isNotFound() } }

        val outsider = createUser("Esi")
        setNumber(outsider, NUMBER)
        show(outsider, group).andExpect { status { isForbidden() } }
        leave(kofi)
        show(kofi, group).andExpect { status { isForbidden() } }
        assertThat(shownIn(kofi)).isEmpty()
    }

    @Test
    fun `changing the number keeps the choices, and removing it hides it everywhere for good`() {
        val other = createGroup(ama, kofi)
        setNumber(kofi, NUMBER)
        listOf(group, other).forEach { show(kofi, it) }

        setNumber(kofi, "+233 20 000 0001")
        listOf(group, other).forEach { assertThat(entry(it, seenBy = ama, of = kofi)).containsEntry("phoneNumber", "+233200000001") }

        setNumber(kofi, "").andExpect { jsonPath("$.phoneNumberShownIn.length()") { value(0) } }
        setNumber(kofi, NUMBER)
        listOf(group, other).forEach { assertThat(entry(it, seenBy = ama, of = kofi)).containsEntry("phoneNumber", null) }
    }

    @Test
    fun `leaving hides it, and it stays hidden after coming back`() {
        setNumber(kofi, NUMBER)
        show(kofi, group)

        leave(kofi)

        assertThat(entry(group, seenBy = ama, of = kofi)).containsEntry("status", "LEFT").containsEntry("phoneNumber", null)
        assertThat(shownIn(kofi)).isEmpty()

        join(kofi)

        assertThat(entry(group, seenBy = ama, of = kofi)).containsEntry("status", "ACTIVE").containsEntry("phoneNumber", null)
        assertThat(entry(group, seenBy = kofi, of = kofi)).containsEntry("phoneNumberShown", false)
    }

    @Test
    fun `being removed hides it`() {
        setNumber(kofi, NUMBER)
        show(kofi, group)

        mockMvc
            .delete("/api/v1/groups/${group.id}/members/${kofi.id}") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }

        assertThat(entry(group, seenBy = ama, of = kofi)).containsEntry("status", "REMOVED").containsEntry("phoneNumber", null)
        assertThat(shownIn(kofi)).isEmpty()
    }

    @Test
    fun `people who left and people outside the group see no member list`() {
        setNumber(kofi, NUMBER)
        show(kofi, group)
        leave(yaw)

        listOf(yaw, createUser("Esi")).forEach { person ->
            val answer =
                mockMvc
                    .get("/api/v1/groups/${group.id}/members") { header("Authorization", person.bearer) }
                    .andExpect { status { isForbidden() } }
                    .andReturn()
            assertThat(answer.response.contentAsString).doesNotContain(DIGITS)
        }
    }

    @Test
    fun `a change that was under way when it was hidden or removed doesn't bring it back`() {
        setNumber(kofi, NUMBER)
        show(kofi, group)

        // An admin changes Kofi's role, and the sync of a token changes his name, with what they read before
        inTransaction {
            val member = checkNotNull(groupMemberRepository.findByGroupIdAndUserId(group.id, kofi.id))
            assertThat(member.phoneNumberShown).isTrue()
            inTransaction { hide(kofi, group).andExpect { status { isNoContent() } } }
            member.role = MemberRole.ADMIN
        }
        assertThat(entry(group, seenBy = ama, of = kofi)).containsEntry("role", "ADMIN").containsEntry("phoneNumber", null)

        inTransaction {
            val user = userRepository.findById(kofi.id).orElseThrow()
            assertThat(user.phoneNumber).isEqualTo(NUMBER)
            inTransaction { setNumber(kofi, "").andExpect { status { isOk() } } }
            user.displayName = "Kofi A"
        }
        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND display_name = 'Kofi A'", kofi.id)).isEqualTo(1)
        assertThat(account(kofi).read<Any?>("$.phoneNumber")).isNull()
    }

    @Test
    fun `it is nowhere else, even while it is shown`(output: CapturedOutput) {
        setNumber(kofi, NUMBER)
        show(kofi, group)
        val activityBefore = count("SELECT count(*) FROM audit_logs WHERE group_id = ?", group.id)
        hide(kofi, group)
        show(kofi, group)
        // Neither an activity nor something to tell anyone
        assertThat(count("SELECT count(*) FROM audit_logs WHERE group_id = ?", group.id)).isEqualTo(activityBefore)
        assertThat(count("SELECT count(*) FROM notifications WHERE group_id = ?", group.id)).isZero()

        val expense = addExpense(paidBy = kofi)
        val code = invite()
        jdbcTemplate.update("UPDATE groups SET join_approval_required = true WHERE id = ?", group.id)
        val esi = createUser("Esi")
        setNumber(esi, NUMBER)
        val joining = post("/api/v1/groups/join", esi, """{"code": "$code"}""")

        val base = "/api/v1/groups/${group.id}"
        val answers =
            listOf(
                "/api/v1/groups",
                "$base/expenses",
                "$base/expenses/$expense",
                "$base/balances",
                "$base/audit-logs",
                "$base/settlements",
                "$base/recurring-expenses",
                "$base/join-requests",
                "$base/invites",
                "/api/v1/account/to-do",
                "/api/v1/notifications",
                "/api/v1/invites/$code",
                "/api/v1/account",
            ).associateWith {
                mockMvc
                    .get(it) { header("Authorization", ama.bearer) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            } + ("the answer to joining" to joining)
        answers.forEach { (path, body) -> assertThat(body).describedAs(path).isNotEmpty().doesNotContain(DIGITS) }
        assertThat(answers.getValue("$base/join-requests")).contains("Esi")
        // The group itself has it in the list of everyone in it, and nowhere besides
        val detail =
            JsonPath.parse(
                mockMvc
                    .get(base) { header("Authorization", ama.bearer) }
                    .andReturn()
                    .response.contentAsString,
            )
        assertThat(detail.read<List<String?>>("$.members[*].phoneNumber")).contains(NUMBER)
        assertThat(detail.delete("$.members").jsonString()).doesNotContain(DIGITS)

        listOf("audit_logs", "notifications", "email_outbox").forEach { table ->
            assertThat(count("SELECT count(*) FROM $table t WHERE t::text LIKE '%$DIGITS%'")).describedAs(table).isZero()
        }
        assertThat(output.all).doesNotContain(DIGITS)
    }

    private fun setNumber(
        user: TestUser,
        number: String,
    ) = patchAccount(user, """{"phoneNumber": "$number"}""")

    private fun patchAccount(
        user: TestUser,
        body: String,
    ): ResultActionsDsl =
        mockMvc.patch("/api/v1/account") {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun show(
        user: TestUser,
        inGroup: Group,
    ) = put(user, inGroup, """{"shown": true}""")

    private fun hide(
        user: TestUser,
        inGroup: Group,
    ) = put(user, inGroup, """{"shown": false}""")

    private fun put(
        user: TestUser,
        inGroup: Group,
        body: String,
    ): ResultActionsDsl =
        mockMvc.put("/api/v1/groups/${inGroup.id}/members/me/phone-number") {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun account(user: TestUser) =
        JsonPath.parse(
            mockMvc
                .get("/api/v1/account") { header("Authorization", user.bearer) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
        )

    private fun shownIn(user: TestUser): List<Pair<String, String>> =
        account(user).read<List<Map<String, String>>>("$.phoneNumberShownIn").map { it.getValue("id") to it.getValue("name") }

    /** One person's entry in the member list, as another one gets it. */
    private fun entry(
        inGroup: Group,
        seenBy: TestUser,
        of: TestUser,
    ): Map<String, Any?> =
        JsonPath
            .parse(
                mockMvc
                    .get("/api/v1/groups/${inGroup.id}/members") { header("Authorization", seenBy.bearer) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
            ).read<List<Map<String, Any?>>>("$")
            .single { it["userId"] == of.id.toString() }

    private fun leave(user: TestUser) = post("/api/v1/groups/${group.id}/leave", user)

    private fun join(user: TestUser) = post("/api/v1/groups/join", user, """{"code": "${invite()}"}""")

    private fun post(
        path: String,
        user: TestUser,
        body: String = "{}",
    ): String =
        mockMvc
            .post(path) {
                header("Authorization", user.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = body
            }.andExpect { status { is2xxSuccessful() } }
            .andReturn()
            .response.contentAsString

    private fun invite(): String =
        groupInviteRepository
            .save(
                GroupInvite(
                    group = group,
                    duration = InviteCodeDuration.ONE_DAY,
                    code = UUID.randomUUID().toString().take(22),
                    expiresAt = Instant.now().plusSeconds(3600),
                    active = true,
                    createdBy = ama.user,
                ),
            ).code

    private fun addExpense(paidBy: TestUser): String =
        JsonPath.read(
            mockMvc
                .post("/api/v1/groups/${group.id}/expenses") {
                    header("Authorization", paidBy.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        """
                        {"title": "Dinner", "amount": 600, "expenseDate": "${LocalDate.now(ZoneOffset.UTC)}",
                         "payers": [{"userId":"${paidBy.id}"}], "splitType": "EXACT",
                         "splits": [{"userId":"${ama.id}","amount":600}]}
                        """.trimIndent()
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString,
            "$.id",
        )

    private fun inTransaction(action: () -> Unit) =
        TransactionTemplate(transactionManager)
            .apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }
            .executeWithoutResult { action() }

    private fun count(
        sql: String,
        vararg args: Any,
    ): Int = jdbcTemplate.queryForObject(sql, Int::class.java, *args)!!

    private companion object {
        const val DIGITS = "233241234567"
        const val NUMBER = "+$DIGITS"
    }
}
