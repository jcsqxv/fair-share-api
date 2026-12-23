package com.devspace.fairshareapi.expenses.recurring.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Setting up a recurring expense and reading it back (FS-067). Nothing here creates an expense. */
class RecurringExpenseIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    // A USD group: Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    // The 20th of next month: a start date whose day is known, so monthly due dates can be worked out
    private val nextMonth20 = today.plusMonths(1).withDayOfMonth(20)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi, yaw)
    }

    /** Other suites' cleanup knows nothing of recurring expenses, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM recurring_expenses WHERE created_by IN (?, ?, ?)", ama.id, kofi.id, yaw.id)
        }
    }

    @Test
    fun `a member sets up monthly rent, paid by two people and shared equally`() {
        val json =
            create(
                kofi,
                rent(
                    payers = """[{"userId":"${ama.id}","amount":90000},{"userId":"${kofi.id}","amount":30000}]""",
                    dayOfMonth = 25,
                ),
            ).andExpect {
                status { isCreated() }
                jsonPath("$.groupId") { value(group.id.toString()) }
                jsonPath("$.createdBy.id") { value(kofi.id.toString()) }
                jsonPath("$.createdBy.displayName") { value("Kofi") }
                jsonPath("$.title") { value("Rent") }
                jsonPath("$.amount") { value(120000) }
                jsonPath("$.currency") { value("USD") }
                jsonPath("$.splitType") { value("EQUAL") }
                jsonPath("$.eachPaidOwnShare") { value(false) }
                jsonPath("$.payers[0].user.displayName") { value("Ama") }
                jsonPath("$.payers[0].amount") { value(90000) }
                jsonPath("$.payers[1].user.displayName") { value("Kofi") }
                jsonPath("$.splits.length()") { value(3) }
                jsonPath("$.splits[0].user.id") { value(ama.id.toString()) }
                jsonPath("$.splits[0].amount") { value(null) }
                jsonPath("$.frequency") { value("MONTHLY") }
                jsonPath("$.dayOfMonth") { value(25) }
                jsonPath("$.startDate") { value(nextMonth20.toString()) }
                jsonPath("$.endDate") { value(null) }
                jsonPath("$.nextDueDate") { value(nextMonth20.withDayOfMonth(25).toString()) }
                jsonPath("$.status") { value("ACTIVE") }
                jsonPath("$.pausedReason") { value(null) }
            }.andReturn()
                .response.contentAsString

        val id = UUID.fromString(JsonPath.read(json, "$.id"))
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM recurring_expenses WHERE id = ?", String::class.java, id))
            .isEqualTo("ACTIVE")
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expenses WHERE group_id = ?", Long::class.java, group.id))
            .isZero()
    }

    @Test
    fun `the first due date follows the schedule`() {
        // A day of the month already passed in the start month falls in the next month
        create(ama, rent(dayOfMonth = 5)).andExpect {
            jsonPath("$.nextDueDate") { value(nextMonth20.plusMonths(1).withDayOfMonth(5).toString()) }
        }
        create(ama, rent(dayOfMonth = 20)).andExpect { jsonPath("$.nextDueDate") { value(nextMonth20.toString()) } }
        // Weekly starts on the start date itself
        create(ama, rent(frequency = "WEEKLY", dayOfMonth = null, startDate = today)).andExpect {
            status { isCreated() }
            jsonPath("$.nextDueDate") { value(today.toString()) }
        }
    }

    @Test
    fun `everyone can pay their own share, with exact amounts`() {
        create(
            ama,
            rent(
                payers = null,
                eachPaidOwnShare = true,
                splitType = "EXACT",
                splits = """[{"userId":"${ama.id}","amount":60000},{"userId":"${kofi.id}","amount":60000}]""",
            ),
        ).andExpect {
            status { isCreated() }
            jsonPath("$.eachPaidOwnShare") { value(true) }
            jsonPath("$.payers.length()") { value(0) }
            jsonPath("$.splits[1].amount") { value(60000) }
        }
    }

    @Test
    fun `a template is checked like an expense`() {
        create(ama, rent(payers = """[{"userId":"${outsider.id}"}]""")).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("is not an active member"))
        }
        create(
            ama,
            rent(splitType = "EXACT", splits = """[{"userId":"${ama.id}","amount":100},{"userId":"${kofi.id}","amount":100}]"""),
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("SPLIT_AMOUNT_MISMATCH") }
        }
        create(ama, rent(payers = null)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("Say who paid"))
        }
        create(ama, rent(title = "")).andExpect { jsonPath("$.error.code") { value("VALIDATION_ERROR") } }
        assertThat(templateCount()).isZero()
    }

    @Test
    fun `the schedule must make sense`() {
        listOf(
            rent(dayOfMonth = null) to "day of the month",
            rent(frequency = "WEEKLY", dayOfMonth = 3) to "day of the month",
            rent(startDate = today.minusDays(1)) to "start date",
            rent(endDate = nextMonth20.minusDays(1)) to "end date",
            // The 25th never comes between the 20th and the 24th
            rent(dayOfMonth = 25, endDate = nextMonth20.plusDays(4)) to "never",
        ).forEach { (body, words) ->
            create(ama, body).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
                jsonPath("$.error.message", containsString(words))
            }
        }
        listOf(rent(dayOfMonth = 29), rent(dayOfMonth = 0), rent(frequency = "DAILY"), rent(frequency = null)).forEach { body ->
            create(ama, body).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            }
        }
        assertThat(templateCount()).isZero()
    }

    @Test
    fun `a retried request with the same key sets up the template once`() {
        val key = UUID.randomUUID()
        val first = create(ama, rent(), key).andExpect { status { isCreated() } }.andReturn().response
        val second = create(ama, rent(), key).andExpect { status { isCreated() } }.andReturn().response

        assertThat(second.getHeader("Idempotent-Replayed")).isEqualTo("true")
        assertThat(JsonPath.read<String>(second.contentAsString, "$.id")).isEqualTo(JsonPath.read<String>(first.contentAsString, "$.id"))
        assertThat(templateCount()).isEqualTo(1)
    }

    @Test
    fun `only active members of a group that is not archived can set one up`() {
        create(outsider, rent()).andExpect { status { isForbidden() } }

        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)
        create(ama, rent()).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        assertThat(templateCount()).isZero()
    }

    @Test
    fun `any member reads a template, and no one outside the group can`() {
        val id = idOf(create(kofi, rent()))
        val other = createGroup(ama, kofi)

        detail(yaw, id).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(id.toString()) }
            jsonPath("$.payers[0].user.displayName") { value("Ama") }
        }
        detail(outsider, id).andExpect { status { isForbidden() } }
        mockMvc
            .get("/api/v1/groups/${other.id}/recurring-expenses/$id") { header("Authorization", ama.bearer) }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("RECURRING_EXPENSE_NOT_FOUND") }
            }
        detail(ama, UUID.randomUUID()).andExpect { status { isNotFound() } }
    }

    @Test
    fun `members list the group's templates, newest first, a page at a time`() {
        val first = idOf(create(ama, rent(title = "Rent")))
        val second = idOf(create(kofi, rent(title = "Internet")))
        val third = idOf(create(yaw, rent(title = "Water")))
        create(ama, rent(), inGroup = createGroup(ama, kofi))

        val ids: List<String> =
            JsonPath.read(
                list(kofi)
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
                "$.content[*].id",
            )
        assertThat(ids).isEqualTo(listOf(third, second, first).map { it.toString() })
        list(kofi, "?size=2").andExpect {
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.page.totalElements") { value(3) }
        }
        list(outsider).andExpect { status { isForbidden() } }
    }

    private fun rent(
        title: String = "Rent",
        payers: String? = """[{"userId":"${ama.id}"}]""",
        eachPaidOwnShare: Boolean = false,
        splitType: String = "EQUAL",
        splits: String = """[{"userId":"${ama.id}"},{"userId":"${kofi.id}"},{"userId":"${yaw.id}"}]""",
        frequency: String? = "MONTHLY",
        dayOfMonth: Int? = 1,
        startDate: LocalDate = nextMonth20,
        endDate: LocalDate? = null,
    ): String =
        listOfNotNull(
            "\"title\": \"$title\"",
            "\"amount\": 120000",
            payers?.let { "\"payers\": $it" },
            "\"eachPaidOwnShare\": $eachPaidOwnShare",
            "\"splitType\": \"$splitType\"",
            "\"splits\": $splits",
            frequency?.let { "\"frequency\": \"$it\"" },
            dayOfMonth?.let { "\"dayOfMonth\": $it" },
            "\"startDate\": \"$startDate\"",
            endDate?.let { "\"endDate\": \"$it\"" },
        ).joinToString(", ", "{", "}")

    private fun create(
        caller: TestUser,
        body: String,
        idempotencyKey: UUID? = null,
        inGroup: Group = group,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${inGroup.id}/recurring-expenses") {
            header("Authorization", caller.bearer)
            idempotencyKey?.let { header("Idempotency-Key", it.toString()) }
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun detail(
        caller: TestUser,
        id: UUID,
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/recurring-expenses/$id") { header("Authorization", caller.bearer) }

    private fun list(
        caller: TestUser,
        query: String = "",
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/recurring-expenses$query") { header("Authorization", caller.bearer) }

    private fun idOf(result: ResultActionsDsl): UUID =
        UUID.fromString(
            JsonPath.read(
                result
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    private fun templateCount(): Long =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM recurring_expenses WHERE group_id = ?", Long::class.java, group.id)!!
}
