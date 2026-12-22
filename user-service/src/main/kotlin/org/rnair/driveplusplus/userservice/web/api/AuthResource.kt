package org.rnair.driveplusplus.userservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.ws.rs.CookieParam
import jakarta.ws.rs.HeaderParam
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.NewCookie
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.openapi.annotations.media.Content
import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUser
import org.rnair.driveplusplus.userservice.application.usecase.LogoutSession
import org.rnair.driveplusplus.userservice.application.usecase.RefreshResult
import org.rnair.driveplusplus.userservice.application.usecase.RefreshSession
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.exceptions.MAX_PASSWORD_LENGTH
import org.rnair.driveplusplus.userservice.web.dtos.LoginRequest
import org.rnair.driveplusplus.userservice.web.dtos.LoginResponse
import java.time.Duration
import java.time.Instant

@Path("/api/v1/auth")
class AuthResource(
    private val authenticateUser: AuthenticateUser,
    private val refreshSession: RefreshSession,
    private val logoutSession: LogoutSession,
) {
    @POST
    @Path("/login")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Signed in",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = LoginResponse::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Invalid email or password",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun login(request: LoginRequest): Response {
        if (request.email.length > MAX_EMAIL_LENGTH || request.password.length > MAX_PASSWORD_LENGTH) {
            throw InvalidCredentialsException()
        }
        val result = authenticateUser.execute(request.email, request.password)
        return tokenResponse(result.accessToken, result.refreshToken, result.refreshTokenExpiresAt)
    }

    @POST
    @Path("/refresh")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Session refreshed",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = LoginResponse::class))],
            ),
            APIResponse(
                responseCode = "401",
                description = "Invalid or expired refresh token",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "403",
                description = "Missing or invalid CSRF header",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun refresh(
        @CookieParam(REFRESH_COOKIE_NAME) refreshToken: String?,
        @HeaderParam(CSRF_HEADER_NAME) csrfHeader: String?,
    ): Response {
        if (csrfHeader != CSRF_HEADER_VALUE) {
            return forbiddenCsrf()
        }
        if (refreshToken.isNullOrBlank()) {
            return unauthorizedRefresh()
        }
        return when (val result = refreshSession.execute(refreshToken)) {
            is RefreshResult.Refreshed -> tokenResponse(result.accessToken, result.refreshToken, result.refreshTokenExpiresAt)
            is RefreshResult.Unauthorized -> unauthorizedRefresh()
        }
    }

    @POST
    @Path("/logout")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(responseCode = "204", description = "Signed out"),
            APIResponse(
                responseCode = "403",
                description = "Missing or invalid CSRF header",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun logout(
        @CookieParam(REFRESH_COOKIE_NAME) refreshToken: String?,
        @HeaderParam(CSRF_HEADER_NAME) csrfHeader: String?,
    ): Response {
        if (csrfHeader != CSRF_HEADER_VALUE) {
            return forbiddenCsrf()
        }
        if (!refreshToken.isNullOrBlank()) {
            logoutSession.execute(refreshToken)
        }
        return Response
            .noContent()
            .header("Cache-Control", "no-store")
            .cookie(clearedRefreshCookie())
            .build()
    }

    private fun tokenResponse(
        accessToken: String,
        refreshToken: String,
        expiresAt: Instant,
    ): Response {
        val maxAgeSeconds =
            Duration
                .between(Instant.now(), expiresAt)
                .seconds
                .coerceIn(0L, Int.MAX_VALUE.toLong())
                .toInt()
        return Response
            .ok(LoginResponse(accessToken))
            .header("Cache-Control", "no-store")
            .cookie(refreshCookie(refreshToken, maxAgeSeconds))
            .build()
    }

    private fun unauthorizedRefresh(): Response =
        Response
            .status(Response.Status.UNAUTHORIZED)
            .type(MediaType.APPLICATION_JSON)
            .header("Cache-Control", "no-store")
            .entity(ProblemDetail(title = "Unauthorized", status = 401, detail = "Invalid or expired refresh token"))
            .cookie(clearedRefreshCookie())
            .build()

    private fun forbiddenCsrf(): Response =
        Response
            .status(Response.Status.FORBIDDEN)
            .type(MediaType.APPLICATION_JSON)
            .entity(ProblemDetail(title = "Forbidden", status = 403, detail = "Missing or invalid CSRF header"))
            .build()

    private fun refreshCookie(
        value: String,
        maxAgeSeconds: Int,
    ): NewCookie =
        NewCookie
            .Builder(REFRESH_COOKIE_NAME)
            .value(value)
            .path(AUTH_COOKIE_PATH)
            .maxAge(maxAgeSeconds)
            .secure(true)
            .httpOnly(true)
            .sameSite(NewCookie.SameSite.STRICT)
            .build()

    private fun clearedRefreshCookie(): NewCookie = refreshCookie("", 0)

    companion object {
        const val MAX_EMAIL_LENGTH = 255
        const val REFRESH_COOKIE_NAME = "dpp_refresh"
        private const val AUTH_COOKIE_PATH = "/api/v1/auth"
        private const val CSRF_HEADER_NAME = "X-DPP-CSRF"
        private const val CSRF_HEADER_VALUE = "1"
    }
}
