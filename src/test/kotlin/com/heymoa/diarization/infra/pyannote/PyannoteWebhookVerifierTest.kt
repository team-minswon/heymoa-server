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

        fun sign(payload: String, key: String = secret): String = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key.toByteArray(), "HmacSHA256"))
            Base64.getEncoder().encodeToString(doFinal(payload.toByteArray()))
        }

        val verifier = PyannoteWebhookVerifier(secret, Duration.ofMinutes(5))

        describe("PyannoteWebhookVerifier") {
            it("서명이 맞으면 통과한다") {
                val ts = now.epochSecond.toString()

                verifier.verify(body, sign("v0:$ts:$body"), ts, now) shouldBe true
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
