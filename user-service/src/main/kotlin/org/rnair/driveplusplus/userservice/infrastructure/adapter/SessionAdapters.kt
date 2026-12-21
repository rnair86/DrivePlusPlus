package org.rnair.driveplusplus.userservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUser
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUserUseCase
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticationResult
import org.rnair.driveplusplus.userservice.application.usecase.LogoutSession
import org.rnair.driveplusplus.userservice.application.usecase.LogoutSessionUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RefreshResult
import org.rnair.driveplusplus.userservice.application.usecase.RefreshSession
import org.rnair.driveplusplus.userservice.application.usecase.RefreshSessionUseCase
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Duration

@ApplicationScoped
class AuthenticateUserAdapter(
    userAccountRepository: UserAccountRepository,
    passwordHasher: PasswordHasher,
    tokenIssuer: TokenIssuer,
    refreshTokenRepository: RefreshTokenRepository,
    @ConfigProperty(name = "dpp.auth.refresh-token.lifetime", defaultValue = "12h")
    refreshTokenLifetime: Duration,
) : AuthenticateUser {
    private val delegate =
        AuthenticateUserUseCase(
            userAccountRepository = userAccountRepository,
            passwordHasher = passwordHasher,
            tokenIssuer = tokenIssuer,
            refreshTokenRepository = refreshTokenRepository,
            refreshTokenLifetime = refreshTokenLifetime,
        )

    @Transactional
    override fun execute(
        email: String,
        password: String,
    ): AuthenticationResult = delegate.execute(email, password)
}

@ApplicationScoped
class RefreshSessionAdapter(
    userAccountRepository: UserAccountRepository,
    refreshTokenRepository: RefreshTokenRepository,
    tokenIssuer: TokenIssuer,
) : RefreshSession {
    private val delegate = RefreshSessionUseCase(userAccountRepository, refreshTokenRepository, tokenIssuer)

    @Transactional
    override fun execute(rawToken: String): RefreshResult = delegate.execute(rawToken)
}

@ApplicationScoped
class LogoutSessionAdapter(
    userAccountRepository: UserAccountRepository,
    refreshTokenRepository: RefreshTokenRepository,
) : LogoutSession {
    private val delegate = LogoutSessionUseCase(userAccountRepository, refreshTokenRepository)

    @Transactional
    override fun execute(rawToken: String) = delegate.execute(rawToken)
}
