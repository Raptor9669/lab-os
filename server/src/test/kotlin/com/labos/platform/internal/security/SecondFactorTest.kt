package com.labos.platform.internal.security

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import java.time.Instant

@Verifies("REQ-SEC-007")
class SecondFactorTest {
    @Test
    fun `a sign-in with a one-time code or a passkey is accepted`() {
        StaffOidcUserService.requireSecondFactor(user(listOf("pwd", "otp")))
        StaffOidcUserService.requireSecondFactor(user(listOf("hwk")))
        StaffOidcUserService.requireSecondFactor(user("otp"))
    }

    @Test
    fun `a sign-in with a password alone, or with no methods at all, is refused`() {
        listOf(user(listOf("pwd")), user(emptyList<String>()), user(null)).forEach { user ->
            val refused = shouldThrow<OAuth2AuthenticationException> { StaffOidcUserService.requireSecondFactor(user) }
            refused.error.errorCode shouldBe StaffOidcUserService.SECOND_FACTOR_REQUIRED
        }
    }

    @Test
    fun `the staff web learns whether to ask for a second factor or that sign-in failed`() {
        redirectFor(OAuth2AuthenticationException(OAuth2Error(StaffOidcUserService.SECOND_FACTOR_REQUIRED))) shouldBe
            "/?sign-in=second-factor"
        redirectFor(OAuth2AuthenticationException(OAuth2Error("access_denied"))) shouldBe "/?sign-in=failed"
        redirectFor(BadCredentialsException("no")) shouldBe "/?sign-in=failed"
    }

    private fun redirectFor(exception: org.springframework.security.core.AuthenticationException): String? {
        val response = MockHttpServletResponse()
        SignInFailureHandler().onAuthenticationFailure(MockHttpServletRequest(), response, exception)
        return response.redirectedUrl
    }

    private fun user(amr: Any?): DefaultOidcUser {
        val issuedAt = Instant.parse("2026-12-14T03:00:00Z")
        val claims = mapOf("sub" to "kc-1") + (amr?.let { mapOf("amr" to it) } ?: emptyMap())
        return DefaultOidcUser(emptyList(), OidcIdToken("token", issuedAt, issuedAt.plusSeconds(60), claims))
    }
}
