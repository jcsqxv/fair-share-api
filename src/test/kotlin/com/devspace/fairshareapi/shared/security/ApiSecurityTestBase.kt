package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.users.domain.ExternalIdentity
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import java.time.Instant
import java.util.UUID

/**
 * Base for API security tests: requests go through the real security filter
 * chain, and each test user logs in with a bearer token that the mocked
 * decoder maps to that user's linked identity.
 */
@AutoConfigureMockMvc
abstract class ApiSecurityTestBase : BaseIntegrationTest() {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var groupRepository: GroupRepository

    @Autowired
    lateinit var groupMemberRepository: GroupMemberRepository

    data class TestUser(
        val user: User,
        val token: String,
    ) {
        val id: UUID get() = user.id
        val bearer: String get() = "Bearer $token"
    }

    /** Creates a user linked to a Keycloak identity and a token that logs in as them. */
    protected fun createUser(name: String): TestUser {
        val unique = UUID.randomUUID()
        val email = "$name-$unique@example.com"
        val subject = "sub-$unique"
        val user = User(email = email, displayName = name)
        user.addExternalIdentity(ExternalIdentity(user = user, providerName = "keycloak", externalSubject = subject))
        val saved = userRepository.save(user)

        val token = "token-$unique"
        val jwt =
            Jwt
                .withTokenValue(token)
                .header("alg", "RS256")
                .subject(subject)
                .issuer("http://localhost/realms/test")
                .claim("email", email)
                .claim("email_verified", true)
                .claim("name", name)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build()
        whenever(jwtDecoder.decode(token)).thenReturn(jwt)
        return TestUser(saved, token)
    }

    protected fun createGroup(
        admin: TestUser,
        vararg members: TestUser,
    ): Group {
        val group =
            groupRepository.save(Group(name = "Group ${UUID.randomUUID()}", currency = "USD", createdBy = admin.user))
        groupMemberRepository.save(
            GroupMember(group = group, user = admin.user, role = MemberRole.ADMIN, status = MemberStatus.ACTIVE),
        )
        members.forEach {
            groupMemberRepository.save(
                GroupMember(group = group, user = it.user, role = MemberRole.MEMBER, status = MemberStatus.ACTIVE),
            )
        }
        return group
    }
}
