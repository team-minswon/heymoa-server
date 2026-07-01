package com.realillust.common.presentation.api.security

import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.CredentialsExpiredException

class BlankAccessTokenAuthenticationException(cause: Throwable) : BadCredentialsException("액세스 토큰이 비어 있습니다.", cause)

class InvalidAccessTokenAuthenticationException(cause: Throwable) :
    BadCredentialsException("액세스 토큰이 올바르지 않습니다.", cause)

class AccessTokenExpiredAuthenticationException(cause: Throwable) :
    CredentialsExpiredException("액세스 토큰이 만료되었습니다.", cause)
