package com.devspace.fairshareapi.features.account.service

import com.devspace.fairshareapi.core.exception.UserAlreadyExistsException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.util.*

class UserServiceTest {

    private val userRepository: UserRepository = mock()
    private val passwordEncoder = BCryptPasswordEncoder()
    private lateinit var service: UserService

    @BeforeEach
    fun setup() {
        service = UserService(userRepository, passwordEncoder)
    }

    @Test
    fun `findByEmail returns user when found`() {
        val user = buildUser()
        whenever(userRepository.findByEmail("test@example.com")).thenReturn(user)

        val result = service.findByEmail("test@example.com")

        assertThat(result.email).isEqualTo("test@example.com")
    }

    @Test
    fun `findByEmail throws UserNotFoundException when not found`() {
        whenever(userRepository.findByEmail("missing@example.com")).thenReturn(null)

        assertThrows<UserNotFoundException> {
            service.findByEmail("missing@example.com")
        }
    }

    @Test
    fun `findById returns user when found`() {
        val user = buildUser()
        whenever(userRepository.findById(user.id!!)).thenReturn(Optional.of(user))

        val result = service.findById(user.id!!)

        assertThat(result.id).isEqualTo(user.id)
    }

    @Test
    fun `findById throws UserNotFoundException when not found`() {
        val userId = UUID.randomUUID()
        whenever(userRepository.findById(userId)).thenReturn(Optional.empty())

        assertThrows<UserNotFoundException> {
            service.findById(userId)
        }
    }

    @Test
    fun `createUser saves and returns user when email is unique`() {
        whenever(userRepository.getEmailUsageCount("new@example.com")).thenReturn(0)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        val result = service.createUser("new@example.com", "Password1", "Test User")

        assertThat(result.email).isEqualTo("new@example.com")
        assertThat(result.displayName).isEqualTo("Test User")
        assertThat(result.passwordHash).isNotEqualTo("Password1") // should be hashed
        verify(userRepository).save(any())
    }

    @Test
    fun `createUser throws UserAlreadyExistsException when email is taken`() {
        whenever(userRepository.getEmailUsageCount("taken@example.com")).thenReturn(1)

        assertThrows<UserAlreadyExistsException> {
            service.createUser("taken@example.com", "Password1", "Test User")
        }
    }

    @Test
    fun `createOAuthUser saves and returns user when email is unique`() {
        whenever(userRepository.getEmailUsageCount("new@example.com")).thenReturn(0)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        val result = service.createOAuthUser("New@Example.com", "MyUser", "http://avatar.jpg")

        assertThat(result.email).isEqualTo("new@example.com")
        assertThat(result.displayName).isEqualTo("MyUser")
        assertThat(result.passwordHash).isNull() // should be null
        assertThat(result.avatarUrl).isEqualTo("http://avatar.jpg")
        verify(userRepository).save(any())
    }

    private fun buildUser() = User(
        id = UUID.randomUUID(),
        email = "test@example.com",
        displayName = "Test User",
        passwordHash = passwordEncoder.encode("Password1")
    )
}
