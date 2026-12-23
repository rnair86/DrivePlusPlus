package com.rnair.drivingplusplus.commons.error

// Every service-specific exception extends one of these three, never plain RuntimeException
abstract class DomainException(
    message: String,
    val errorType: String = "about:blank",
) : RuntimeException(message)

abstract class NotFoundException(
    message: String,
    errorType: String = "about:blank",
) : DomainException(message, errorType)

abstract class ConflictException(
    message: String,
    errorType: String = "about:blank",
) : DomainException(message, errorType)

abstract class ValidationException(
    message: String,
    errorType: String = "about:blank",
) : DomainException(message, errorType)
