package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/**
 * V36 adds an expense's photos, V37 moves every receipt and payer proof into them, and V38 keeps the same file from
 * being on an expense twice. Runs in a schema of its own, filled as it was before.
 */
class ExpensePhotoMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "expense_photo_migration_test"
    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val yaw = UUID.randomUUID()
    private val group = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        migrate("35")
        inSchema {
            mapOf(ama to "Ama", kofi to "Kofi", yaw to "Yaw").forEach { (id, name) ->
                jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, ?, ?)", id, "$name@example.com", name)
            }
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Trip', 'GHS', ?)", group, ama)
        }
    }

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `replies stored for retries of adding an expense get an empty list of photos`() {
        val expense = storeReply("EXPENSE_CREATE", """{"title": "Dinner", "receiptUrl": null}""")
        val unfinished = storeReply("EXPENSE_CREATE", null)
        val recurring = storeReply("RECURRING_EXPENSE_CREATE", """{"title": "Rent"}""")
        val settlement = storeReply("SETTLEMENT_CREATE", "\"${UUID.randomUUID()}\"")
        val settlementBefore = reply(settlement)

        migrate("36")

        assertThat(reply(expense)).contains("\"photos\": []").contains("Dinner")
        assertThat(reply(unfinished)).isNull()
        assertThat(reply(recurring)).isEqualTo("""{"title": "Rent"}""")
        assertThat(reply(settlement)).isEqualTo(settlementBefore)
    }

    @Test
    fun `a receipt becomes a photo by whoever added the expense, and a proof one by its payer`() {
        val dinner = expense(by = ama, receipt = "receipts/dinner.jpg", proofs = mapOf(kofi to "payment-proofs/kofi.jpg", yaw to null))
        val rent = expense(by = kofi, receipt = null, proofs = mapOf(ama to "payment-proofs/ama.png", yaw to "payment-proofs/yaw.png"))
        val plain = expense(by = ama, receipt = null, proofs = mapOf(ama to null))

        migrate("37")

        assertThat(photos(dinner)).containsExactlyInAnyOrder("receipts/dinner.jpg" to ama, "payment-proofs/kofi.jpg" to kofi)
        assertThat(photos(rent)).containsExactlyInAnyOrder("payment-proofs/ama.png" to ama, "payment-proofs/yaw.png" to yaw)
        assertThat(photos(plain)).isEmpty()
    }

    @Test
    fun `a moved photo has the date it was last attached, or the expense's if the activity log doesn't say`() {
        val dinner =
            expense(
                by = ama,
                receipt = "receipts/new.jpg",
                proofs =
                    mapOf(
                        kofi to "payment-proofs/kofi.jpg",
                        yaw to "payment-proofs/yaw.jpg",
                    ),
            )
        logged(dinner, "2026-03-02T10:00:00Z", mapOf("receiptKey" to "receipts/old.jpg"))
        logged(dinner, "2026-03-03T10:00:00Z", mapOf("receiptKey" to "receipts/new.jpg"))
        logged(dinner, "2026-03-04T10:00:00Z", mapOf("payerId" to "$kofi", "proofKey" to "payment-proofs/kofi.jpg"))
        logged(dinner, "2026-03-05T10:00:00Z", mapOf("title" to "Edited"))

        migrate("37")

        assertThat(addedAt("receipts/new.jpg")).isEqualTo(Instant.parse("2026-03-03T10:00:00Z"))
        assertThat(addedAt("payment-proofs/kofi.jpg")).isEqualTo(Instant.parse("2026-03-04T10:00:00Z"))
        assertThat(addedAt("payment-proofs/yaw.jpg")).isEqualTo(CREATED_AT)
    }

    @Test
    fun `nothing is lost from a deleted expense, or from one with more than five photos`() {
        val deleted = expense(by = ama, receipt = "receipts/deleted.jpg", proofs = mapOf(kofi to "payment-proofs/deleted.jpg"))
        inSchema { jdbcTemplate.update("UPDATE expenses SET deleted_at = now() WHERE id = ?", deleted) }
        val payers = List(6) { UUID.randomUUID() }
        inSchema {
            payers.forEach {
                jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, ?, 'Payer')", it, "$it@example.com")
            }
        }
        val crowded = expense(by = ama, receipt = "receipts/crowded.jpg", proofs = payers.associateWith { "payment-proofs/$it.jpg" })

        migrate("37")

        assertThat(photos(deleted)).hasSize(2)
        assertThat(photos(crowded)).hasSize(7)
    }

    @Test
    fun `the old columns are gone, and the activity log is untouched`() {
        val dinner = expense(by = ama, receipt = "receipts/dinner.jpg", proofs = mapOf(kofi to null))
        logged(dinner, "2026-03-02T10:00:00Z", mapOf("receiptKey" to "receipts/dinner.jpg"))

        migrate("37")

        val oldColumns =
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ?
                AND (table_name, column_name) IN (('expenses', 'receipt_key'), ('expense_payers', 'proof_key'))
                """.trimIndent(),
                Int::class.java,
                schema,
            )
        assertThat(oldColumns).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT after ->> 'receiptKey' FROM $schema.audit_logs WHERE resource_id = ?",
                String::class.java,
                dinner,
            ),
        ).isEqualTo("receipts/dinner.jpg")
    }

    @Test
    fun `older photos stay, and an expense can't have the same file twice`() {
        val dinner = expense(by = ama, receipt = "receipts/dinner.jpg", proofs = mapOf(kofi to "payment-proofs/kofi.jpg"))
        val rent = expense(by = ama, receipt = null, proofs = mapOf(ama to null))
        migrate("37")
        val before = photos(dinner)

        migrate("38")

        // Neither older photo has a fingerprint, so they don't clash with each other
        assertThat(photos(dinner)).containsExactlyInAnyOrderElementsOf(before).hasSize(2)
        addPhoto(dinner, "a".repeat(64))
        addPhoto(rent, "a".repeat(64))
        assertThrows<DuplicateKeyException> { addPhoto(dinner, "a".repeat(64)) }
    }

    private fun addPhoto(
        expense: UUID,
        sha256: String,
    ) = inSchema {
        jdbcTemplate.update(
            "INSERT INTO expense_photos (id, expense_id, photo_key, added_by, sha256) VALUES (?, ?, 'expense-photos/a.jpg', ?, ?)",
            UUID.randomUUID(),
            expense,
            ama,
            sha256,
        )
    }

    /** An expense that each person in [proofs] paid 100 of, with their proof if they had one. */
    private fun expense(
        by: UUID,
        receipt: String?,
        proofs: Map<UUID, String?>,
    ): UUID {
        val id = UUID.randomUUID()
        val amount = proofs.size * 100L
        inSchema {
            jdbcTemplate.update(
                """
                INSERT INTO expenses (id, group_id, title, amount, split_type, created_by, receipt_key, created_at,
                                      original_currency, original_amount, exchange_rate, rate_date)
                VALUES (?, ?, 'Dinner', ?, 'EQUAL', ?, ?, ?, 'GHS', ?, 1, CURRENT_DATE)
                """.trimIndent(),
                id,
                group,
                amount,
                by,
                receipt,
                Timestamp.from(CREATED_AT),
                amount,
            )
            proofs.forEach { (payer, proof) ->
                jdbcTemplate.update(
                    "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount, proof_key) VALUES (?, ?, ?, 100, 100, ?)",
                    UUID.randomUUID(),
                    id,
                    payer,
                    proof,
                )
            }
            jdbcTemplate.update(
                """
                INSERT INTO expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate, original_amount)
                VALUES (?, ?, ?, ?, 'GHS', 1, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                id,
                by,
                amount,
                amount,
            )
        }
        return id
    }

    private fun logged(
        expense: UUID,
        at: String,
        after: Map<String, String>,
    ) = inSchema {
        jdbcTemplate.update(
            """
            INSERT INTO audit_logs (id, timestamp, actor_id, group_id, action, resource_type, resource_id, after)
            VALUES (?, ?, ?, ?, 'EXPENSE_UPDATED', 'EXPENSE', ?, ?::jsonb)
            """.trimIndent(),
            UUID.randomUUID(),
            Timestamp.from(Instant.parse(at)),
            ama,
            group,
            expense,
            after.entries.joinToString(", ", "{", "}") { "\"${it.key}\": \"${it.value}\"" },
        )
    }

    private fun photos(expense: UUID): List<Pair<String, UUID>> =
        jdbcTemplate.query(
            "SELECT photo_key, added_by FROM $schema.expense_photos WHERE expense_id = ?",
            { rs, _ -> rs.getString("photo_key") to rs.getObject("added_by", UUID::class.java) },
            expense,
        )

    private fun addedAt(key: String): Instant =
        jdbcTemplate
            .queryForObject("SELECT added_at FROM $schema.expense_photos WHERE photo_key = ?", Timestamp::class.java, key)!!
            .toInstant()

    private fun storeReply(
        scope: String,
        response: String?,
    ): UUID {
        val key = UUID.randomUUID()
        inSchema {
            jdbcTemplate.update(
                "INSERT INTO idempotency_keys (user_id, idempotency_key, scope, request_hash, response) VALUES (?, ?, ?, ?, ?::jsonb)",
                ama,
                key,
                scope,
                "0".repeat(64),
                response,
            )
        }
        return key
    }

    private fun reply(key: UUID): String? =
        jdbcTemplate.queryForObject(
            "SELECT response::text FROM $schema.idempotency_keys WHERE idempotency_key = ?",
            String::class.java,
            key,
        )

    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
        }
    }

    private fun migrate(target: String) {
        Flyway
            .configure()
            .dataSource(dataSource)
            .schemas(schema)
            .locations("classpath:db/migration")
            .target(target)
            .load()
            .migrate()
    }

    private companion object {
        val CREATED_AT: Instant = Instant.parse("2026-02-01T09:00:00Z")
    }
}
