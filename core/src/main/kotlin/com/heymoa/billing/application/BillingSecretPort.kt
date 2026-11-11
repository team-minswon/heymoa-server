package com.heymoa.billing.application

import com.heymoa.billing.domain.SecretText

/**
 * 빌링키·authKey 같은 PG 비밀값을 저장 전에 암호화하고 지문을 만든다. 구현은 api 의 `billing/infra/crypto` 다.
 * 원문은 로그·JSON·예외 메시지에 남기지 않는다 — 꺼내는 자리는 PG 어댑터에 넘기기 직전뿐이다.
 */
interface BillingSecretPort {
    /** 암호문에 같이 저장하는 키 버전. 키를 돌릴 때 옛 행을 가려 읽는다. */
    val keyVersion: String

    /** 키가 구성됐는가. 운영 기본값은 비어 있다 — 그때 [encrypt]·[decrypt]·[digest] 는 프로그래밍 오류로 던진다. */
    val configured: Boolean

    fun encrypt(secret: SecretText): ByteArray

    fun decrypt(ciphertext: ByteArray): SecretText

    /** keyed HMAC. 빌링키 지문·callback state digest·callback 지문이 같은 키로 만든다. 같은 입력은 늘 같은 값이다. */
    fun digest(value: String): ByteArray
}
