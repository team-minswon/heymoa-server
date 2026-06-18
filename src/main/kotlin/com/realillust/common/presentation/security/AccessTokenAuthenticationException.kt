package com.realillust.common.presentation.security

import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.CredentialsExpiredException

class BlankAccessTokenAuthenticationException(
    cause: Throwable,
) : BadCredentialsException("Access token is blank.", cause)

class InvalidAccessTokenAuthenticationException(
    cause: Throwable,
) : BadCredentialsException("Invalid access token.", cause)

class AccessTokenExpiredAuthenticationException(
    cause: Throwable,
) : CredentialsExpiredException("Access token has expired.", cause)
