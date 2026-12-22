package com.devspace.fairshareapi.users.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID
import javax.sql.DataSource

/** V14 replaces stored image URLs with storage keys; old URLs are dropped, not kept as keys (FS-057). */
class ImageKeyMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val schema = "v14_migration_test"

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `V14 drops stored image URLs and adds a column for the provider's picture`() {
        migrate("13")
        val userId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val expenseId = UUID.randomUUID()
        jdbcTemplate.update(
            "INSERT INTO $schema.users (id, email, display_name, avatar_url) VALUES (?, 'a@example.com', 'Ama', 'https://tracker.example/a.png')",
            userId,
        )
        jdbcTemplate.update(
            "INSERT INTO $schema.groups (id, name, currency, created_by) VALUES (?, 'Trip', 'GHS', ?)",
            groupId,
            userId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO $schema.expenses (id, group_id, payer_id, title, amount, split_type, created_by, receipt_url,
                                          original_currency, original_amount, exchange_rate, rate_date)
            VALUES (?, ?, ?, 'Dinner', 100, 'EQUAL', ?, 'https://tracker.example/r.png', 'GHS', 100, 1, CURRENT_DATE)
            """.trimIndent(),
            expenseId,
            groupId,
            userId,
            userId,
        )

        migrate("14")

        val user =
            jdbcTemplate.queryForMap("SELECT avatar_key, provider_avatar_url FROM $schema.users WHERE id = ?", userId)
        assertThat(user["avatar_key"]).isNull()
        assertThat(user["provider_avatar_url"]).isNull()
        assertThat(
            jdbcTemplate.queryForObject("SELECT receipt_key FROM $schema.expenses WHERE id = ?", String::class.java, expenseId),
        ).isNull()
        val oldColumns =
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = ? AND column_name IN ('avatar_url', 'receipt_url')
                """.trimIndent(),
                Int::class.java,
                schema,
            )
        assertThat(oldColumns).isZero()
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
}
