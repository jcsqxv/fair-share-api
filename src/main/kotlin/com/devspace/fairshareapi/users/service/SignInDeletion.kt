package com.devspace.fairshareapi.users.service

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.net.http.HttpClient
import java.time.Duration

/**
 * Deletes the email, password and sessions someone signs in with. FairShare's Keycloak has an address for it
 * (keycloak-theme/sign-up-limit), which deletes only the person whose token it gets, so the API needs no rights there.
 */
@Component
class SignInDeletion(
    @param:Value($$"${app.account-deletion.sign-in-url}") private val url: String,
    @Value($$"${app.account-deletion.sign-in-timeout}") timeout: Duration,
) {
    private val logger = LoggerFactory.getLogger(SignInDeletion::class.java)

    // Follows no redirect, so the token goes nowhere else
    private val restClient: RestClient =
        RestClient
            .builder()
            .requestFactory(
                JdkClientHttpRequestFactory(
                    HttpClient
                        .newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .connectTimeout(timeout)
                        .build(),
                ).apply { setReadTimeout(timeout) },
            ).build()

    /**
     * Whether the sign-in of [accessToken]'s owner is gone. Never throws: the account is deleted by now. No answer, or
     * an error in Keycloak, gets one more try, which is safe as Keycloak says yes for someone who is gone already.
     */
    fun delete(accessToken: String): Boolean {
        repeat(ATTEMPTS) { attempt ->
            try {
                val status =
                    restClient
                        .delete()
                        .uri(url)
                        .headers { it.setBearerAuth(accessToken) }
                        .retrieve()
                        .toBodilessEntity()
                        .statusCode
                if (status == HttpStatus.NO_CONTENT) return true
                logger.warn("Keycloak didn't delete a sign-in: it answered {}", status.value())
                return false
            } catch (ex: RestClientException) {
                logger.warn("Keycloak didn't delete a sign-in, attempt={}: {}", attempt + 1, ex.message)
                if (ex !is ResourceAccessException && ex !is HttpServerErrorException) return false
            }
        }
        return false
    }

    private companion object {
        const val ATTEMPTS = 2
    }
}
