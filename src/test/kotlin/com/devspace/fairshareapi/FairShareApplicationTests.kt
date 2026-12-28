package com.devspace.fairshareapi

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.queryForObject
import javax.sql.DataSource
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@SpringBootTest
class FairShareApplicationTests : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `application context loads`() {
        assertNotNull(dataSource, "DataSource should be initialized")
        assertNotNull(jdbcTemplate, "JdbcTemplate should be initialized")
    }

    @Test
    fun `database connection is valid`() {
        dataSource.connection.use { connection ->
            assertNotNull(connection, "Database connection should not be null")
            assertTrue(connection.isValid(2), "Database connection should be valid")
        }
    }

    @Test
    fun `flyway migrations are applied`() {
        val tableExists =
            jdbcTemplate.queryForObject<Int>(
                """
                SELECT COUNT(*) 
                FROM information_schema.tables 
                WHERE UPPER(table_name) = 'FLYWAY_SCHEMA_HISTORY'
                """.trimIndent(),
            )
        assertTrue(tableExists!! > 0, "Flyway schema history table should exist")
    }
}
