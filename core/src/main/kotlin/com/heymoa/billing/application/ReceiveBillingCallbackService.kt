package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingCallbackOutcome
import com.heymoa.billing.application.dto.BillingCallbackReceived
import com.heymoa.billing.application.dto.ReceiveBillingCallbackCommand
import com.heymoa.billing.application.exception.BillingCallbackRejectedException
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * PG 카드 인증 callback intake(로그인 불필요). state 는 등록 하나를 가리킬 뿐 로그인·ADMIN 을 대신하지 않는다.
 *
 * 성공은 CREATED → AUTHORIZED 로 authKey 암호문과 customerKey 대조 결과만 남긴다 — 발급·승인·권한은 하지 않는다. 같은 callback 의
 * 재수신은 저장된 수신을 재사용하고 다른 authKey 로 덮지 않는다. 실패는 시작 전 등록만 CANCELED 로 닫는다. 이미 시작된 등록은 역행시키지
 * 않고 현재 상태를 돌려준다. 잠그는 것은 setup 행 하나다(root 를 잡지 않는다). 결제 비밀값이 구성되지 않았으면(운영 기본값) 검증 실패와
 * 같은 거절이다.
 */
@Service
class ReceiveBillingCallbackService(
    private val setups: SetupRepository,
    private val secrets: BillingSecretPort,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 미구성 경고는 프로세스당 한 번만 남긴다 — 공개 경로라 누구나 반복해 부를 수 있다. */
    private val warnedUnconfigured = AtomicBoolean(false)

    @Transactional
    operator fun invoke(command: ReceiveBillingCallbackCommand): BillingCallbackReceived {
        // 결제 비밀값이 없으면 어떤 state 도 맞을 수 없다. 위조 state 와 같은 거절로 접어 같은 303 을 낸다
        if (!secrets.configured) {
            if (warnedUnconfigured.compareAndSet(false, true)) {
                log.warn("결제 카드 등록 callback 거절: setupId={}, reason=secret_unconfigured", command.setupId)
            }
            throw BillingCallbackRejectedException()
        }
        val setup = setups.findByStateDigestForUpdate(secrets.digest(command.state))
            ?.takeIf { it.id == command.setupId }
            ?: throw BillingSetupNotFoundException()
        val now = clock.instant()
        if (setup.status.closableBeforeStart && setup.expiresAt <= now) {
            setups.save(setup.apply { expire() })
            log.info("결제 카드 등록 callback 거절: setupId={}, reason=expired", command.setupId)
            return receivedOf(setup)
        }
        when (command.outcome) {
            BillingCallbackOutcome.SUCCESS -> authorize(setup, command)
            BillingCallbackOutcome.FAIL -> cancel(setup, command)
        }
        return receivedOf(setup)
    }

    private fun authorize(setup: Setup, command: ReceiveBillingCallbackCommand) {
        val authKey = command.authKey?.takeIf { it.isNotBlank() }
        val customerKey = command.customerKey?.takeIf { it.isNotBlank() }
        if (authKey == null || customerKey == null || customerKey != setup.providerCustomerKey) {
            throw BillingCallbackRejectedException()
        }
        val fingerprint = secrets.digest("$authKey\u0000$customerKey")
        when (setup.status) {
            SetupStatus.CREATED -> {
                // authKey 는 발급이 끝나거나 등록이 닫히면 지운다. 그 전까지 등록 만료 시각까지만 보관한다
                setup.authorize(secrets.encrypt(SecretText(authKey)), setup.expiresAt, fingerprint)
                setups.save(setup)
                log.info("결제 카드 인증 수신 완료: setupId={}", setup.id)
            }

            SetupStatus.AUTHORIZED -> if (setup.callbackFingerprint?.contentEquals(fingerprint) != true) {
                log.info("결제 카드 인증 수신 무시: setupId={}, reason=different_callback", setup.id)
            }

            else -> log.info("결제 카드 인증 수신 무시: setupId={}, status={}", setup.id, setup.status)
        }
    }

    private fun cancel(setup: Setup, command: ReceiveBillingCallbackCommand) {
        if (!setup.status.closableBeforeStart) {
            log.info("결제 카드 인증 실패 수신 무시: setupId={}, status={}", setup.id, setup.status)
            return
        }
        val code = sanitize(command.errorCode)
        setups.save(setup.apply { cancel(code) })
        log.info("결제 카드 등록 취소 완료: setupId={}, reason={}", setup.id, code)
    }

    private fun receivedOf(setup: Setup) = BillingCallbackReceived(requireNotNull(setup.id), setup.status)

    companion object {
        private val CODE = Regex("[A-Z0-9_]{1,64}")

        /** PG 오류 코드는 정해진 모양만 남기고 나머지는 하나로 접는다. 원문 메시지는 저장·렌더링하지 않는다. */
        fun sanitize(code: String?): String = code?.takeIf { CODE.matches(it) } ?: "PROVIDER_ERROR"
    }
}
