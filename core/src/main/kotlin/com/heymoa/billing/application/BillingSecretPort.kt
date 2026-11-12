package com.heymoa.billing.application

import com.heymoa.billing.domain.SecretText

/**
 * 빌링키 같은 PG 비밀값을 저장 전에 암호화한다. 구현은 api 의 `billing/infra/crypto` 다.
 * 원문은 로그·JSON·예외 메시지에 남기지 않는다 — 꺼내는 자리는 PG 어댑터에 넘기기 직전뿐이다.
 */
interface BillingSecretPort {
    /** 암호문에 같이 저장하는 키 버전. 키를 돌릴 때 옛 행을 가려 읽는다. */
    val keyVersion: String

    fun encrypt(secret: SecretText): ByteArray

    /** 키가 비어 있으면(운영 기본값) 둘 다 프로그래밍 오류로 던진다. */
    fun decrypt(ciphertext: ByteArray): SecretText
}
