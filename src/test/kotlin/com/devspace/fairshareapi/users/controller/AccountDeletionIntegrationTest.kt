package com.devspace.fairshareapi.users.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.devspace.fairshareapi.users.service.FakeKeycloak
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.everyItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Deleting an account anonymises the person and keeps the group's money history. */
class AccountDeletionIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    // In a USD group, Ama is the admin and Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        keycloak.reset()
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi, yaw)
    }

    @Test
    fun `a settled member's account is anonymised, and the group keeps its history`() {
        // Kofi paid for dinner shared with Yaw, and Yaw paid him back: both are square
        val expense = expense(paidBy = kofi, 600, kofi, yaw)
        settlement(from = yaw, to = kofi, 300, "CONFIRMED")
        val subject = subjectOf(kofi)
        jdbcTemplate.update(
            """INSERT INTO audit_logs (id, "timestamp", actor_id, group_id, action, resource_type, resource_id, ip_address)
               VALUES (?, now(), ?, ?, 'GROUP_UPDATED', 'GROUP', ?, '203.0.113.9')""",
            UUID.randomUUID(),
            kofi.id,
            group.id,
            group.id,
        )
        listOf(kofi, yaw).forEach {
            mockMvc.put("/api/v1/account/seen/tour") { header("Authorization", it.bearer) }.andExpect { status { isNoContent() } }
        }

        deleteAccount(kofi).andExpect { status { isOk() } }

        assertThat(count("SELECT count(*) FROM user_seen WHERE user_id = ?", kofi.id)).isZero()
        assertThat(count("SELECT count(*) FROM user_seen WHERE user_id = ?", yaw.id)).isEqualTo(1)
        val row = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", kofi.id)
        assertThat(row["display_name"]).isEqualTo("Deleted user")
        assertThat(row["email"]).isEqualTo("deleted-${kofi.id}@deleted.invalid")
        assertThat(row["avatar_key"]).isNull()
        assertThat(row["provider_avatar_url"]).isNull()
        assertThat(row["deleted_at"]).isNotNull()
        assertThat(count("SELECT count(*) FROM external_identities WHERE user_id = ?", kofi.id)).isZero()
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = ?", kofi.id)).isZero()
        assertThat(count("SELECT count(*) FROM email_outbox WHERE user_id = ?", kofi.id)).isZero()
        assertThat(count("SELECT count(*) FROM audit_logs WHERE actor_id = ? AND ip_address IS NOT NULL", kofi.id)).isZero()
        assertThat(memberStatus(kofi)).isEqualTo("LEFT")
        // Only a hash of the login is kept, to refuse old tokens
        assertThat(count("SELECT count(*) FROM deleted_identities WHERE subject_hash = ?", sha256("keycloak:$subject"))).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM deleted_identities WHERE subject_hash = ?", subject)).isZero()
        // Audited without personal details
        val audit =
            jdbcTemplate.queryForMap(
                """SELECT resource_type, "after"::text AS after FROM audit_logs WHERE action = 'ACCOUNT_DELETED' AND actor_id = ?""",
                kofi.id,
            )
        assertThat(audit["resource_type"]).isEqualTo("USER")
        assertThat(audit["after"] as String).doesNotContain("Kofi", kofi.user.email)

        // The money records stay, under the placeholder
        mockMvc.get("/api/v1/groups/${group.id}/expenses/$expense") { header("Authorization", ama.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.payers[0].displayName") { value("Deleted user") }
        }
        assertThat(count("SELECT count(*) FROM expense_splits WHERE user_id = ?", kofi.id)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM settlements WHERE recipient_id = ?", kofi.id)).isEqualTo(1)
        mockMvc.get("/api/v1/groups/${group.id}/balances") { header("Authorization", ama.bearer) }.andExpect { status { isOk() } }
    }

    @Test
    fun `the phone number, where it was shown and the payment details go at once`() {
        fun send(
            method: HttpMethod,
            path: String,
            body: String,
        ) = mockMvc
            .request(method, path) {
                header("Authorization", kofi.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = body
            }.andExpect { status { is2xxSuccessful() } }
        send(HttpMethod.PATCH, "/api/v1/account", """{"phoneNumber": "+233241234567"}""")
        send(HttpMethod.PUT, "/api/v1/groups/${group.id}/members/me/phone-number", """{"shown": true}""")
        send(
            HttpMethod.POST,
            "/api/v1/account/payment-details",
            """{"kind": "MOBILE_MONEY", "service": "MTN MoMo", "number": "0241234567", "accountName": "Kofi Mensah"}""",
        )

        deleteAccount(kofi).andExpect { status { isOk() } }

        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND phone_number IS NOT NULL", kofi.id)).isZero()
        assertThat(count("SELECT count(*) FROM group_members WHERE user_id = ? AND phone_number_shown", kofi.id)).isZero()
        assertThat(count("SELECT count(*) FROM payment_details WHERE user_id = ?", kofi.id)).isZero()
        assertThat(count("SELECT count(*) FROM email_outbox WHERE user_id = ?", kofi.id)).isZero()
        val members =
            mockMvc
                .get("/api/v1/groups/${group.id}/members") { header("Authorization", ama.bearer) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        assertThat(members).contains("Deleted user").doesNotContain("233241234567")
    }

    @Test
    fun `the others are told in the app, without the person's name`() {
        deleteAccount(kofi).andExpect { status { isOk() } }

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT ${shown("title")} AS title FROM notifications WHERE group_id = ? AND type = 'MEMBER_LEFT'",
                String::class.java,
                group.id,
            ),
        ).containsExactly("Deleted user left ${group.name}", "Deleted user left ${group.name}")
    }

    @Test
    fun `notifications the others got about the person no longer show their name`() {
        // Kofi paid for dinner shared with Yaw, and Yaw paid him back: Yaw was told Kofi added it
        expense(paidBy = kofi, 600, kofi, yaw)
        settlement(from = yaw, to = kofi, 300, "CONFIRMED")

        deleteAccount(kofi).andExpect { status { isOk() } }

        mockMvc.get("/api/v1/notifications?groupId=${group.id}") { header("Authorization", yaw.bearer) }.andExpect {
            status { isOk() }
            // Newest first: being told the person left, then the expense they added
            jsonPath("$.content[1].type") { value("EXPENSE_ADDED") }
            jsonPath("$.content[1].title") { value("Deleted user added Dinner") }
            jsonPath("$.content[*].title") { value(everyItem(not(containsString("Kofi")))) }
        }
    }

    @Test
    fun `the deleted person's token stops working, and signing in again starts afresh`() {
        val subject = subjectOf(kofi)
        deleteAccount(kofi).andExpect { status { isOk() } }

        mockMvc.get("/api/v1/account") { header("Authorization", kofi.bearer) }.andExpect { status { isUnauthorized() } }

        // A token from a later sign-in with the same login makes a new, empty account
        val fresh = "fresh-${UUID.randomUUID()}"
        whenever(jwtDecoder.decode(fresh)).thenReturn(jwt(fresh, subject, kofi.user.email, issuedAt = Instant.now().plusSeconds(2)))
        mockMvc.get("/api/v1/account") { header("Authorization", "Bearer $fresh") }.andExpect {
            status { isOk() }
            jsonPath("$.email") { value(kofi.user.email.lowercase()) }
            jsonPath("$.id") { value(org.hamcrest.Matchers.not(kofi.id.toString())) }
        }
        mockMvc.get("/api/v1/groups") { header("Authorization", "Bearer $fresh") }.andExpect {
            jsonPath("$.content.length()") { value(0) }
        }
    }

    @Test
    fun `deletion is refused while money is owed, a payment is pending or the person is the last admin`() {
        expense(paidBy = ama, 600, ama, kofi)
        val other = createGroup(yaw, kofi)
        settlement(from = kofi, to = yaw, 100, "PENDING", inGroup = other)

        deleteAccount(kofi).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ACCOUNT_DELETION_BLOCKED") }
            jsonPath("$.error.details.length()") { value(2) }
            jsonPath("$.error.details[?(@.field == '${group.id}')].message") { exists() }
            jsonPath("$.error.details[?(@.field == '${other.id}')].message") { exists() }
        }
        // Ama owns the only admin seat in a group with other members
        deleteAccount(ama).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ACCOUNT_DELETION_BLOCKED") }
        }

        // Nothing changed
        assertThat(memberStatus(kofi)).isEqualTo("ACTIVE")
        assertThat(
            jdbcTemplate.queryForObject("SELECT display_name FROM users WHERE id = ?", String::class.java, kofi.id),
        ).isEqualTo("Kofi")
        assertThat(count("SELECT count(*) FROM external_identities WHERE user_id = ?", kofi.id)).isEqualTo(1)
        assertThat(keycloak.requests).isEmpty()
    }

    @Test
    fun `the sign-in is deleted as well, with the person's token, once the account is deleted for good`() {
        var deletedBefore = 0
        keycloak.answers =
            listOf {
                // Another connection sees only what is committed
                deletedBefore = count("SELECT count(*) FROM users WHERE id = ? AND deleted_at IS NOT NULL", kofi.id)
                204
            }

        deleteAccount(kofi).andExpect {
            status { isOk() }
            jsonPath("$.signInDeleted") { value(true) }
        }

        assertThat(keycloak.requests).containsExactly("DELETE ${kofi.bearer}")
        assertThat(deletedBefore).isEqualTo(1)
    }

    @Test
    fun `when Keycloak refuses or fails, the account stays deleted and the answer says so`() {
        listOf(kofi to 403, yaw to 500).forEach { (person, status) ->
            keycloak.answers = listOf(FakeKeycloak.answering(status))

            deleteAccount(person).andExpect {
                status { isOk() }
                jsonPath("$.signInDeleted") { value(false) }
            }

            assertThat(isDeleted(person)).isTrue()
        }
    }

    @Test
    fun `an old sign-in, also with a token refreshed just now, or an unknown one deletes nothing`() {
        val now = Instant.now()
        val refused =
            mapOf(
                "too old" to now.minusSeconds(5 * 60 + 5).epochSecond,
                "missing" to null,
                "not a time" to "now",
                "in the future" to now.plusSeconds(3600).epochSecond,
            )
        refused.forEach { (why, signedInAt) ->
            mockMvc.delete("/api/v1/account") { header("Authorization", signInAgain(kofi, signedInAt)) }.andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("FRESH_SIGN_IN_REQUIRED") }
            }
            assertThat(isDeleted(kofi)).describedAs(why).isFalse()
        }
        assertThat(memberStatus(kofi)).isEqualTo("ACTIVE")
        assertThat(keycloak.requests).isEmpty()

        val justInTime = signInAgain(kofi, now.minusSeconds(4 * 60).epochSecond)
        mockMvc.delete("/api/v1/account") { header("Authorization", justInTime) }.andExpect { status { isOk() } }
        assertThat(isDeleted(kofi)).isTrue()
    }

    @Test
    fun `without a token nobody is asked`() {
        mockMvc.delete("/api/v1/account").andExpect { status { isUnauthorized() } }

        assertThat(keycloak.requests).isEmpty()
    }

    @Test
    fun `asking twice, or twice at once, deletes one account once`() {
        val statuses =
            Executors.newFixedThreadPool(2).use { pool ->
                pool
                    .invokeAll(List(2) { Callable { deleteAccount(kofi).andReturn().response.status } })
                    .map { it.get() }
            }

        assertThat(statuses).containsOnlyOnce(200)
        // The other came too late for the token, or for the account
        assertThat(statuses - 200).allMatch { it == 401 || it == 403 }
        deleteAccount(kofi).andExpect { status { isUnauthorized() } }
        assertThat(keycloak.requests).hasSize(1)
        assertThat(isDeleted(ama) || isDeleted(yaw)).isFalse()
    }

    @Test
    fun `a group whose only active member is deleting is archived`() {
        val solo = createGroup(yaw)

        deleteAccount(yaw).andExpect { status { isOk() } }

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM groups WHERE id = ?", String::class.java, solo.id)).isEqualTo("ARCHIVED")
    }

    @Test
    fun `the uploaded avatar is removed from storage`() {
        mockMvc
            .multipart("/api/v1/account/avatar") {
                file(MockMultipartFile("file", "me.png", MediaType.IMAGE_PNG_VALUE, PNG))
                header("Authorization", kofi.bearer)
            }.andExpect { status { isOk() } }
        assertThat(objectKeys()).hasSize(1)

        deleteAccount(kofi).andExpect { status { isOk() } }

        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `a pending join request is withdrawn`() {
        val other = createGroup(ama)
        jdbcTemplate.update(
            "INSERT INTO group_join_requests (id, group_id, user_id) VALUES (?, ?, ?)",
            UUID.randomUUID(),
            other.id,
            kofi.id,
        )

        deleteAccount(kofi).andExpect { status { isOk() } }

        assertThat(count("SELECT count(*) FROM group_join_requests WHERE user_id = ? AND status = 'PENDING'", kofi.id)).isZero()
    }

    private fun deleteAccount(user: TestUser): ResultActionsDsl = mockMvc.delete("/api/v1/account") { header("Authorization", user.bearer) }

    private fun isDeleted(user: TestUser): Boolean =
        count("SELECT count(*) FROM users WHERE id = ? AND deleted_at IS NOT NULL", user.id) == 1

    /** A new token of the same person, who signed in at [signedInAt]. */
    private fun signInAgain(
        user: TestUser,
        signedInAt: Any?,
    ): String {
        val token = "again-${UUID.randomUUID()}"
        val claims = jwt(token, subjectOf(user), user.user.email, issuedAt = Instant.now())
        whenever(jwtDecoder.decode(token)).thenReturn(
            Jwt
                .withTokenValue(token)
                .headers { it += claims.headers }
                .claims { all ->
                    all += claims.claims
                    signedInAt?.let { all["auth_time"] = it }
                }.build(),
        )
        return "Bearer $token"
    }

    private fun expense(
        paidBy: TestUser,
        amount: Long,
        vararg among: TestUser,
    ): String {
        val share = amount / among.size
        val splits = among.joinToString(",") { """{"userId":"${it.id}","amount":$share}""" }
        val json =
            mockMvc
                .post("/api/v1/groups/${group.id}/expenses") {
                    header("Authorization", paidBy.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        """
                        {"title": "Dinner", "amount": $amount, "expenseDate": "$today",
                         "payers": [{"userId":"${paidBy.id}"}], "splitType": "EXACT", "splits": [$splits]}
                        """.trimIndent()
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return com.jayway.jsonpath.JsonPath
            .read(json, "$.id")
    }

    private fun settlement(
        from: TestUser,
        to: TestUser,
        amount: Long,
        status: String,
        inGroup: Group = group,
    ) = transactionTemplate.executeWithoutResult {
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, resolved_at)
            VALUES (?, ?, ?, ?, ?, ?, 'TRANSACTION_REFERENCE', 'MOMO-1', ${if (status == "PENDING") "NULL" else "now()"})
            """.trimIndent(),
            UUID.randomUUID(),
            inGroup.id,
            from.id,
            to.id,
            amount,
            status,
        )
    }

    private fun subjectOf(user: TestUser): String =
        jdbcTemplate.queryForObject("SELECT external_subject FROM external_identities WHERE user_id = ?", String::class.java, user.id)!!

    private fun memberStatus(user: TestUser): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM group_members WHERE group_id = ? AND user_id = ?",
            String::class.java,
            group.id,
            user.id,
        )

    private fun count(
        sql: String,
        vararg args: Any,
    ): Int = jdbcTemplate.queryForObject(sql, Int::class.java, *args)!!

    private fun sha256(value: String): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    private fun jwt(
        token: String,
        subject: String,
        email: String,
        issuedAt: Instant,
    ): Jwt =
        Jwt
            .withTokenValue(token)
            .header("alg", "RS256")
            .subject(subject)
            .issuer("http://localhost/realms/test")
            .claim("email", email)
            .claim("email_verified", true)
            .claim("name", "Kofi")
            .issuedAt(issuedAt)
            .expiresAt(issuedAt.plusSeconds(300))
            .build()
}
