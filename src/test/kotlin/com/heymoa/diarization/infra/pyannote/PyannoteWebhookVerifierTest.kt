package com.heymoa.diarization.infra.pyannote

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * **서명 검증이 유일한 문지기다.** 경로가 공개라 아무나 POST 할 수 있다.
 */
class PyannoteWebhookVerifierTest :
    DescribeSpec({
        val secret = "webhook-secret-not-a-real-one"
        val now = Instant.parse("2026-08-18T10:00:00Z")
        val body = """{"jobId":"j-1","status":"succeeded"}"""

        fun mac(payload: String, key: String = secret): ByteArray = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key.toByteArray(), "HmacSHA256"))
            doFinal(payload.toByteArray())
        }

        fun sign(payload: String, key: String = secret): String = Base64.getEncoder().encodeToString(mac(payload, key))

        /** **업체가 실제로 보내는 모양.** 문서 설명은 base64 인데 코드 예시와 실물은 hex 다. */
        fun signHex(payload: String, key: String = secret): String =
            mac(payload, key).joinToString("") { "%02x".format(it) }

        val verifier = PyannoteWebhookVerifier(secret, Duration.ofMinutes(5))

        describe("PyannoteWebhookVerifier") {
            it("서명이 맞으면 통과한다") {
                val ts = now.epochSecond.toString()

                verifier.verify(body, sign("v0:$ts:$body"), ts, now) shouldBe true
            }

            // **여기가 급소다.** base64 로만 읽던 동안 정상 webhook 이 전부 401 로 튕겼고,
            // 워치독이 결과를 대신 주워 와서 아무 신호도 안 남았다.
            it("hex 로 온 서명도 통과한다 — 업체가 보내는 것이 이쪽이다") {
                val ts = now.epochSecond.toString()

                verifier.verify(body, signHex("v0:$ts:$body"), ts, now) shouldBe true
            }

            it("hex 라도 다른 비밀로 서명하면 거절한다") {
                val ts = now.epochSecond.toString()

                verifier.verify(body, signHex("v0:$ts:$body", key = "다른비밀"), ts, now) shouldBe false
            }

            it("본문이 한 글자라도 다르면 거절한다") {
                val ts = now.epochSecond.toString()

                verifier.verify("""{"jobId":"j-2","status":"succeeded"}""", sign("v0:$ts:$body"), ts, now) shouldBe
                    false
            }

            it("다른 비밀로 서명하면 거절한다") {
                val ts = now.epochSecond.toString()

                verifier.verify(body, sign("v0:$ts:$body", "다른-비밀"), ts, now) shouldBe false
            }

            // **업체는 문서에 「seconds」라고 적어 놓고 밀리초를 보낸다.** 초로 읽으면 서기
            // 5만 년이 되어 창 검사에서 전부 걸리고, HMAC 이 맞는데도 401 이 된다.
            it("밀리초로 온 타임스탬프도 읽는다 — 업체가 보내는 것이 이쪽이다") {
                val ms = (now.epochSecond * 1_000).toString()

                verifier.verify(body, signHex("v0:$ms:$body"), ms, now) shouldBe true
            }

            it("밀리초라도 창을 벗어나면 거절한다") {
                val ms = (now.minusSeconds(3_600).epochSecond * 1_000).toString()

                verifier.verify(body, signHex("v0:$ms:$body"), ms, now) shouldBe false
            }

            it("타임스탬프가 창을 벗어나면 거절한다") {
                // 재생 공격 — 옛 요청을 그대로 다시 보내는 것
                val old = now.minus(Duration.ofMinutes(10)).epochSecond.toString()

                verifier.verify(body, sign("v0:$old:$body"), old, now) shouldBe false
            }

            it("미래로 조작한 타임스탬프도 거절한다") {
                val future = now.plus(Duration.ofMinutes(10)).epochSecond.toString()

                verifier.verify(body, sign("v0:$future:$body"), future, now) shouldBe false
            }

            it("서명이 base64 가 아니면 거절한다") {
                verifier.verify(body, "!!!not-base64!!!", now.epochSecond.toString(), now) shouldBe false
            }

            it("타임스탬프가 숫자가 아니면 거절한다") {
                verifier.verify(body, sign("v0:x:$body"), "x", now) shouldBe false
            }

            it("비밀이 비어 있으면 전부 거절한다") {
                // 키를 안 넣고 배포하면 아무나 통과하는 것이 아니라 **아무도 못 통과해야** 한다.
                // 서명은 진짜 비밀로 만든 멀쩡한 값을 준다 — 그래도 막혀야 한다
                val ts = now.epochSecond.toString()

                PyannoteWebhookVerifier("", Duration.ofMinutes(5))
                    .verify(body, sign("v0:$ts:$body"), ts, now) shouldBe false
            }
        }
    })
