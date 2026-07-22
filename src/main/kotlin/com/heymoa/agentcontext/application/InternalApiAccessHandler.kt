package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.exception.InternalApiUnauthorizedException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.security.MessageDigest
import kotlin.text.Charsets.UTF_8

/**
 * 내부 API 호출자 검증 — heymoa-ai가 보내는 X-Internal-Token 공유 시크릿을 대조한다.
 * 네트워크 차단(ingress)은 추가 방어선이고, 애플리케이션 레벨에서 호출자를 강제한다.
 * 전 /internal 경로 확장(분석 콜백 포함)은 APP-122에서 진행한다.
 */
@Component
class InternalApiAccessHandler(@Value("\${internal-api.token}") private val token: String) {
    fun requireInternalCaller(providedToken: String?) {
        if (providedToken == null ||
            !MessageDigest.isEqual(token.toByteArray(UTF_8), providedToken.toByteArray(UTF_8))
        ) {
            throw InternalApiUnauthorizedException("내부 API 토큰이 유효하지 않습니다.")
        }
    }
}
