package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.notifications.service.SecurityEmails
import com.devspace.fairshareapi.users.domain.ExternalIdentity
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.ExternalIdentityRepository
import com.devspace.fairshareapi.users.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.exception.ConstraintViolationException
import org.hibernate.exception.ConstraintViolationException.ConstraintKind
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.time.Instant

class IdentitySyncServiceTest {
    private val userRepository: UserRepository = mock()
    private val externalIdentityRepository: ExternalIdentityRepository = mock()
    private val transactionManager: PlatformTransactionManager = mock()
    private val securityEmails: SecurityEmails = mock()
    private val defaultProviderName = "keycloak"

    private lateinit var service: IdentitySyncService

    @BeforeEach
    fun setup() {
        whenever(transactionManager.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
        service =
            IdentitySyncService(
                userRepository = userRepository,
                defaultProviderName = defaultProviderName,
                externalIdentityRepository = externalIdentityRepository,
                deletedIdentities = mock(),
                transactionTemplate = TransactionTemplate(transactionManager),
                securityEmails = securityEmails,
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
                        "picture" to "https://new-avatar.png",
                    ),
            )
        val user = buildUser(displayName = "Old Name", providerAvatarUrl = "https://old-avatar.png")
        val identity = ExternalIdentity(user = user, providerName = defaultProviderName, externalSubject = "sub-123")

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(identity)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] }

        val result = service.syncUser(jwt)

        assertThat(result.id).isEqualTo(user.id)
        assertThat(result.displayName).isEqualTo("Updated Name")
        assertThat(result.providerAvatarUrl).isEqualTo("https://new-avatar.png")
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
                        "email_verified" to true,
                        "name" to "Same Name",
                        "picture" to "https://avatar.png",
                    ),
            )
        val user = buildUser(displayName = "Same Name", providerAvatarUrl = "https://avatar.png")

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
    fun `syncUser knows someone who signs in another way for the first time, whatever their email`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims = mapOf("email" to "new@example.com", "name" to "Test User", "identity_provider" to "google"),
            )
        val user = buildUser()
        user.addExternalIdentity(ExternalIdentity(user, defaultProviderName, "sub-123"))
        whenever(externalIdentityRepository.findFirstByExternalSubject("sub-123"))
            .thenReturn(user.externalIdentities.single())

        val result = service.syncUser(jwt)

        assertThat(result.id).isEqualTo(user.id)
        assertThat(result.externalIdentities.map { it.providerName }).containsExactlyInAnyOrder("keycloak", "google")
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
                        "email_verified" to true,
                        "name" to "New User",
                        "picture" to "https://new-avatar.png",
                    ),
            )

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(null)
        whenever(userRepository.findByEmail("new@example.com")).thenReturn(null)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        val result = service.syncUser(jwt)

        assertThat(result.email).isEqualTo("new@example.com")
        assertThat(result.displayName).isEqualTo("New User")
        assertThat(result.providerAvatarUrl).isEqualTo("https://new-avatar.png")
        assertThat(result.profileLastUpdatedBy).isEqualTo(defaultProviderName)
        assertThat(result.externalIdentities).hasSize(1)
        assertThat(result.externalIdentities.first().externalSubject).isEqualTo("sub-123")
        verify(userRepository).save(any())
    }

    @Test
    fun `syncUser keeps a name the user set, but still records the provider's latest picture`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims =
                    mapOf(
                        "email" to "test@example.com",
                        "name" to "New Name",
                        "picture" to "https://new-avatar.png",
                    ),
            )
        val user = buildUser(displayName = "User Name", providerAvatarUrl = "https://user-avatar.png")
        user.profileLastUpdatedBy = "USER"
        val identity = ExternalIdentity(user = user, providerName = defaultProviderName, externalSubject = "sub-123")

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(identity)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] }

        val result = service.syncUser(jwt)

        assertThat(result.displayName).isEqualTo("User Name")
        // The picture has its own column; an uploaded avatar still wins over it in responses
        assertThat(result.providerAvatarUrl).isEqualTo("https://new-avatar.png")
        assertThat(result.profileLastUpdatedBy).isEqualTo("USER")
        verify(userRepository).save(user)
    }

    @Test
    fun `syncUser ignores a provider picture that is not an https link`() {
        listOf("http://insecure.example/a.png", "javascript:alert(1)", "data:image/png;base64,AAAA").forEach { picture ->
            val jwt =
                mockJwt(
                    subject = "sub-123",
                    claims = mapOf("email" to "test@example.com", "name" to "Same Name", "picture" to picture),
                )
            val user = buildUser(displayName = "Same Name")
            val identity = ExternalIdentity(user = user, providerName = defaultProviderName, externalSubject = "sub-123")
            whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
                .thenReturn(identity)

            val result = service.syncUser(jwt)

            assertThat(result.providerAvatarUrl).isNull()
        }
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
            assertThrows<InvalidBearerTokenException> {
                service.syncUser(jwt)
            }
        assertThat(ex.message).contains("no usable email")
    }

    @Test
    fun `syncUser rejects unverified email matching an existing user without linking`() {
        val jwt =
            mockJwt(
                subject = "attacker-sub",
                claims =
                    mapOf(
                        "email" to "test@example.com",
                        "email_verified" to false,
                        "name" to "Attacker",
                    ),
            )
        val victim = buildUser()

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "attacker-sub"))
            .thenReturn(null)
        whenever(userRepository.findByEmail("test@example.com")).thenReturn(victim)

        assertThrows<InvalidBearerTokenException> { service.syncUser(jwt) }

        assertThat(victim.externalIdentities).isEmpty()
        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser rejects unverified email with no matching user without provisioning`() {
        val jwt =
            mockJwt(
                subject = "attacker-sub",
                claims =
                    mapOf(
                        "email" to "unclaimed@example.com",
                        "email_verified" to false,
                        "name" to "Attacker",
                    ),
            )

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "attacker-sub"))
            .thenReturn(null)
        whenever(userRepository.findByEmail("unclaimed@example.com")).thenReturn(null)

        assertThrows<InvalidBearerTokenException> { service.syncUser(jwt) }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser treats a missing email_verified claim as unverified`() {
        val jwt =
            mockJwt(
                subject = "attacker-sub",
                claims =
                    mapOf(
                        "email" to "test@example.com",
                        "name" to "Attacker",
                    ),
            )
        val victim = buildUser()

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "attacker-sub"))
            .thenReturn(null)
        whenever(userRepository.findByEmail("test@example.com")).thenReturn(victim)

        assertThrows<InvalidBearerTokenException> { service.syncUser(jwt) }

        assertThat(victim.externalIdentities).isEmpty()
        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser treats a non-boolean email_verified claim as unverified`() {
        val jwt =
            mockJwt(
                subject = "attacker-sub",
                claims =
                    mapOf(
                        "email" to "unclaimed@example.com",
                        "email_verified" to "yes",
                        "name" to "Attacker",
                    ),
            )

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "attacker-sub"))
            .thenReturn(null)
        whenever(userRepository.findByEmail("unclaimed@example.com")).thenReturn(null)

        assertThrows<InvalidBearerTokenException> { service.syncUser(jwt) }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser rejects a token without a subject before any lookup`() {
        val jwt =
            mockJwt(
                subject = null,
                claims =
                    mapOf(
                        "email" to "test@example.com",
                        "email_verified" to true,
                        "name" to "No Subject",
                    ),
            )

        assertThrows<InvalidBearerTokenException> { service.syncUser(jwt) }

        verify(externalIdentityRepository, never()).findByProviderNameAndExternalSubject(any(), any())
        verify(userRepository, never()).findByEmail(any())
        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser keeps stored email when known identity sends an unverified changed email`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims =
                    mapOf(
                        "email" to "changed@example.com",
                        "email_verified" to false,
                        "name" to "Test User",
                    ),
            )
        val user = buildUser(email = "test@example.com", displayName = "Test User")
        val identity = ExternalIdentity(user = user, providerName = defaultProviderName, externalSubject = "sub-123")

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(identity)

        val result = service.syncUser(jwt)

        assertThat(result.id).isEqualTo(user.id)
        assertThat(result.email).isEqualTo("test@example.com")
        verify(userRepository, never()).save(any())
    }

    @Test
    fun `syncUser updates stored email when known identity sends a verified changed email`() {
        val jwt =
            mockJwt(
                subject = "sub-123",
                claims =
                    mapOf(
                        "email" to "changed@example.com",
                        "email_verified" to true,
                        "name" to "Test User",
                    ),
            )
        val user = buildUser(email = "test@example.com", displayName = "Test User")
        val identity = ExternalIdentity(user = user, providerName = defaultProviderName, externalSubject = "sub-123")

        whenever(externalIdentityRepository.findByProviderNameAndExternalSubject(defaultProviderName, "sub-123"))
            .thenReturn(identity)
        whenever(userRepository.replaceEmail(eq(user.id), eq("test@example.com"), eq("changed@example.com"), any())).thenReturn(1)

        val result = service.syncUser(jwt)

        assertThat(result.email).isEqualTo("changed@example.com")
        verify(securityEmails).emailChanged(user.id, "test@example.com")
    }

    @Test
    fun `syncUser does not try again when another kind of constraint is broken`() {
        val violation = violation(ConstraintKind.CHECK)
        whenever(userRepository.save(any<User>())).thenThrow(violation)

        val thrown = assertThrows<DataIntegrityViolationException> { service.syncUser(newPersonJwt()) }

        assertThat(thrown).isSameAs(violation)
        verify(userRepository).save(any())
    }

    @Test
    fun `syncUser gives up when a unique constraint keeps breaking`() {
        whenever(userRepository.save(any<User>())).thenThrow(violation(ConstraintKind.UNIQUE))

        assertThrows<DataIntegrityViolationException> { service.syncUser(newPersonJwt()) }

        verify(userRepository, times(3)).save(any())
        verify(transactionManager, times(3)).rollback(any())
    }

    private fun newPersonJwt() =
        mockJwt(
            subject = "sub-123",
            claims = mapOf("email" to "new@example.com", "email_verified" to true, "name" to "New User"),
        )

    private fun violation(kind: ConstraintKind) =
        DataIntegrityViolationException(
            "refused",
            ConstraintViolationException("refused", SQLException("refused"), "insert", kind, "some_constraint"),
        )

    private fun mockJwt(
        subject: String?,
        claims: Map<String, Any?>,
    ): Jwt {
        val jwt: Jwt = mock()
        whenever(jwt.subject).thenReturn(subject)
        claims.forEach { (key, value) ->
            whenever(jwt.getClaimAsString(key)).thenReturn(value?.toString())
            whenever(jwt.getClaim<Any>(key)).thenReturn(value)
        }
        return jwt
    }

    private fun buildUser(
        email: String = "test@example.com",
        displayName: String = "Test User",
        providerAvatarUrl: String? = null,
    ) = User(
        email = email,
        displayName = displayName,
        providerAvatarUrl = providerAvatarUrl,
        defaultCurrency = "USD",
        profileLastUpdatedBy = defaultProviderName,
        createdAt = Instant.now(),
    )
}
