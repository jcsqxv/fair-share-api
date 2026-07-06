package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.users.domain.ExternalIdentity
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.ExternalIdentityRepository
import com.devspace.fairshareapi.users.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.security.oauth2.jwt.Jwt
import java.time.Instant
import java.util.UUID

class IdentitySyncServiceTest {
    private val userRepository: UserRepository = mock()
    private val externalIdentityRepository: ExternalIdentityRepository = mock()
    private val defaultProviderName = "keycloak"

    private lateinit var service: IdentitySyncService

    @BeforeEach
    fun setup() {
        service =
            IdentitySyncService(
                userRepository = userRepository,
                defaultProviderName = defaultProviderName,
                externalIdentityRepository = externalIdentityRepository,
            )
    }

    @Test
    fun `syncUser returns existing user and updates profile if identity exists`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims =
                    mapOf(
                        "email" to "test@example.com",
                        "name" to "Updated Name",
                        "picture" to "http://new-avatar.png",
                    ),
            )
        val user = buildUser(displayName = "Old Name", avatarUrl = "http://old-avatar.png")
        val identity = ExternalIdentity(user = user, providerName = defaultProviderName, externalSubject = "sub-123")

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(identity)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] }

        val result = service.syncUser(jwt)

        assertThat(result.id).isEqualTo(user.id)
        assertThat(result.displayName).isEqualTo("Updated Name")
        assertThat(result.avatarUrl).isEqualTo("http://new-avatar.png")
        verify(userRepository).save(user)
    }

    @Test
    fun `syncUser links identity to existing local user when email matches`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims =
                    mapOf(
                        "email" to "test@example.com",
                        "name" to "Same Name",
                        "picture" to "http://avatar.png",
                    ),
            )
        val user = buildUser(displayName = "Same Name", avatarUrl = "http://avatar.png")

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(null)
        whenever(userRepository.findByEmail("test@example.com")).thenReturn(user)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] }

        val result = service.syncUser(jwt)

        assertThat(result.id).isEqualTo(user.id)
        assertThat(result.externalIdentities).hasSize(1)
        assertThat(result.externalIdentities.first().externalSubject).isEqualTo("sub-123")
        // Profile didn't change, so save should not be called
        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser provisions new user when no identity and no matching email`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims =
                    mapOf(
                        "email" to "new@example.com",
                        "name" to "New User",
                        "picture" to "http://new-avatar.png",
                    ),
            )

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(null)
        whenever(userRepository.findByEmail("new@example.com")).thenReturn(null)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        val result = service.syncUser(jwt)

        assertThat(result.email).isEqualTo("new@example.com")
        assertThat(result.displayName).isEqualTo("New User")
        assertThat(result.avatarUrl).isEqualTo("http://new-avatar.png")
        assertThat(result.profileLastUpdatedBy).isEqualTo(defaultProviderName)
        assertThat(result.externalIdentities).hasSize(1)
        assertThat(result.externalIdentities.first().externalSubject).isEqualTo("sub-123")
        verify(userRepository).save(any())
    }

    @Test
    fun `syncUser skips name and avatar update if profileLastUpdatedBy is USER`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims =
                    mapOf(
                        "email" to "test@example.com",
                        "name" to "New Name",
                        "picture" to "http://new-avatar.png",
                    ),
            )
        val user = buildUser(displayName = "User Name", avatarUrl = "http://user-avatar.png")
        user.profileLastUpdatedBy = "USER"
        val identity = ExternalIdentity(user = user, providerName = defaultProviderName, externalSubject = "sub-123")

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(identity)

        val result = service.syncUser(jwt)

        assertThat(result.displayName).isEqualTo("User Name")
        assertThat(result.avatarUrl).isEqualTo("http://user-avatar.png")
        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser throws exception when email claim is missing`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims = mapOf("name" to "No Email User"),
            )

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(null)

        val ex =
            assertThrows<IllegalStateException> {
                service.syncUser(jwt)
            }
        assertThat(ex.message).contains("missing the 'email' claim")
    }

    private fun mockJwt(
        subject: String,
        claims: Map<String, Any?>,
    ): Jwt {
        val jwt: Jwt = mock()
        whenever(jwt.subject).thenReturn(subject)
        claims.forEach { (key, value) ->
            whenever(jwt.getClaimAsString(key)).thenReturn(value?.toString())
        }
        return jwt
    }

    private fun buildUser(
        id: UUID = UUID.randomUUID(),
        email: String = "test@example.com",
        displayName: String = "Test User",
        avatarUrl: String? = null,
    ) = User(
        id = id,
        email = email,
        displayName = displayName,
        avatarUrl = avatarUrl,
        defaultCurrency = "USD",
        profileLastUpdatedBy = defaultProviderName,
        createdAt = Instant.now(),
    )
}
