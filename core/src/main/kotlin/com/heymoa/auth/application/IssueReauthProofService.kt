package com.heymoa.auth.application

import com.heymoa.auth.domain.AccountProvider
import com.heymoa.shared.application.ReauthProofPort
import com.heymoa.shared.domain.ReauthPurpose
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * Google 재로그인 콜백에서 증명을 발급한다(PRO-69, APP-1378). 재로그인을 시작한 사람([expectedUserId], 시작 때 로그인 쿠키에서
 * 읽었다)과 Google 계정이 가리키는 사람이 같고, 그 Google 로그인이 최근이어야 한다.
 *
 * 최근의 기준은 ID 토큰 `auth_time` 이다. Google 은 이 값을 콘솔 설정을 켠 클라이언트에만 싣는다 — 없으면
 * `auth.reauth.require-auth-time` 이 정한다(기본 false: 방금 끝난 OAuth 왕복 자체를 증명으로 본다. 탈취한 HeyMoa 쿠키만으로는
 * 같은 Google 계정의 로그인을 지날 수 없다).
 */
@Service
class IssueReauthProofService(
    private val accounts: AccountRepository,
    private val users: UserRepository,
    private val proofs: ReauthProofPort,
    private val properties: AuthProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(command: Command): Outcome {
        val account = accounts.findByProviderIdAndAccountId(command.provider, command.providerAccountId)
        if (account == null || account.userId != command.expectedUserId || !users.isActive(account.userId)) {
            return reject(command, REASON_ACCOUNT_MISMATCH)
        }
        val reauth = properties.reauth
        val authTime = command.authTime
        if (authTime == null && reauth.requireAuthTime) return reject(command, REASON_AUTH_TIME_MISSING)
        if (authTime != null && authTime.isBefore(clock.instant().minus(reauth.maxAuthAge))) {
            return reject(command, REASON_STALE_LOGIN)
        }
        val proof = proofs.issue(command.expectedUserId, command.purpose)
        log.info(
            "재로그인 확인 완료: userId={}, purpose={}, authTimePresent={}",
            command.expectedUserId,
            command.purpose,
            authTime != null,
        )
        return Outcome.Issued(proof)
    }

    private fun reject(command: Command, reason: String): Outcome {
        log.info("재로그인 확인 거절: userId={}, purpose={}, reason={}", command.expectedUserId, command.purpose, reason)
        return Outcome.Rejected(reason)
    }

    data class Command(
        val provider: AccountProvider,
        val providerAccountId: String,
        val expectedUserId: String,
        val purpose: ReauthPurpose,
        val authTime: Instant?,
    )

    sealed interface Outcome {
        data class Issued(val proof: String) : Outcome

        data class Rejected(val reason: String) : Outcome
    }

    companion object {
        const val REASON_ACCOUNT_MISMATCH = "account_mismatch"
        const val REASON_AUTH_TIME_MISSING = "auth_time_missing"
        const val REASON_STALE_LOGIN = "stale_login"
    }
}
