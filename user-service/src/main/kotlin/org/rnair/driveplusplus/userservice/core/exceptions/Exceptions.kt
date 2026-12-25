package org.rnair.driveplusplus.userservice.core.exceptions

import com.rnair.drivingplusplus.commons.error.ConflictException
import com.rnair.drivingplusplus.commons.error.NotFoundException
import com.rnair.drivingplusplus.commons.error.ValidationException
import org.rnair.driveplusplus.userservice.core.model.UserId

class EmailAlreadyRegisteredException(
    email: String,
) : ConflictException("Email already registered: $email", "urn:dpp:email-already-registered")

class MinorMissingGuardianContactException :
    ValidationException("Guardian contact is required for students under 18", "urn:dpp:minor-missing-guardian")

class UserNotFoundException(
    id: UserId,
) : NotFoundException("User not found: ${id.value}", "urn:dpp:user-not-found")

class InvalidCredentialsException : ValidationException("Invalid email or password", "urn:dpp:invalid-credentials")

const val MAX_PASSWORD_LENGTH = 128

class NegativeYearsExperienceException : ValidationException("yearsExperience must be 0 or more", "urn:dpp:negative-years-experience")

class PasswordTooLongException : ValidationException("Password must be at most $MAX_PASSWORD_LENGTH characters")
