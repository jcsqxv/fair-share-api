package com.devspace.fairshareapi.shared

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.exception.ConstraintViolationException
import org.hibernate.exception.ConstraintViolationException.ConstraintKind
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import java.util.UUID

/** Inserts go to the database in batches, and a batch that fails reports it differently than a single statement. */
class BatchedViolationIntegrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var userRepository: UserRepository

    @Test
    fun `a violated constraint still has its kind and name, and the row stays out of the message`() {
        val email = "twice-${UUID.randomUUID()}@example.com"
        userRepository.save(User(email = email, displayName = "Ama"))

        val failure = assertThrows<DataIntegrityViolationException> { userRepository.save(User(email = email, displayName = "Ama")) }

        val violation = failure.cause as ConstraintViolationException
        assertThat(violation.kind).isEqualTo(ConstraintKind.UNIQUE)
        assertThat(violation.constraintName).contains("email")
        assertThat(generateSequence<Throwable>(failure) { it.cause }.joinToString { it.message.orEmpty() })
            .contains("Batch entry")
            .doesNotContain(email)
    }
}
