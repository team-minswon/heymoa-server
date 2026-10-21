package com.heymoa.notification.infra

import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException.Reason
import com.heymoa.notification.domain.NotificationKind.MEETING_AUTO_ENDED
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.shared.infra.MailUnsubscribeProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val USER_ID = "0HZX2K7M9Q4AA"

class UnsubscribeTokenCodecTest :
    DescribeSpec({
        val clock = Clock.fixed(Instant.parse("2026-10-22T00:00:00Z"), ZoneOffset.UTC)
        fun codec(keyId: Int = 1, key: String = "unsubscribe-secret") =
            UnsubscribeTokenCodec(MailUnsubscribeProperties(keyId, key, "https://api.heymoa.app"), clock)

        fun reason(token: String, codec: UnsubscribeTokenCodec = codec()) =
            shouldThrow<InvalidUnsubscribeTokenException> { codec.read(token) }.reason

        /** 코덱과 같은 방식으로 임의 payload 를 서명한다 — 서명은 맞지만 내용이 틀린 토큰을 만든다. */
        fun forge(payload: String, keyId: Int = 1, key: String = "unsubscribe-secret"): String {
            val encoder = Base64.getUrlEncoder().withoutPadding()
            val body = "$keyId.${encoder.encodeToString(payload.toByteArray())}"
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }
            return "$body.${encoder.encodeToString(mac.doFinal(body.toByteArray()))}"
        }

        it("서명한 토큰을 왕복 복원하고, URL 에 그대로 실을 수 있으며 사용자 이메일을 담지 않는다") {
            val token = codec().issue(USER_ID, MEETING_AUTO_ENDED, 2)

            val read = codec().read(token)

            read.userId shouldBe USER_ID
            read.kind shouldBe MEETING_AUTO_ENDED
            read.version shouldBe 2
            Regex("[A-Za-z0-9_.-]+").matches(token) shouldBe true
            String(Base64.getUrlDecoder().decode(token.split(".")[1])) shouldNotContain "@"
        }

        it("서명이 틀리면 BAD_SIGNATURE") {
            val token = codec().issue(USER_ID, MEETING_PAUSED_REMINDER, 0)

            reason(token.dropLast(2) + "xx") shouldBe Reason.BAD_SIGNATURE
            reason(token, codec(key = "other-secret")) shouldBe Reason.BAD_SIGNATURE
        }

        it("키를 회전하면 새 토큰은 새 번호로 서명되고 이전 번호의 토큰은 UNKNOWN_KEY") {
            val old = codec(keyId = 1).issue(USER_ID, MEETING_PAUSED_REMINDER, 0)
            val rotated = codec(keyId = 2, key = "rotated-secret")

            val fresh = rotated.issue(USER_ID, MEETING_PAUSED_REMINDER, 0)

            fresh.substringBefore(".") shouldBe "2"
            rotated.read(fresh).userId shouldBe USER_ID
            reason(old, rotated) shouldBe Reason.UNKNOWN_KEY
        }

        it("서명 키가 없으면 발급하지 못하고 모든 토큰을 UNKNOWN_KEY 로 거절한다") {
            val token = codec().issue(USER_ID, MEETING_PAUSED_REMINDER, 0)

            shouldThrow<IllegalStateException> { codec(key = "").issue(USER_ID, MEETING_PAUSED_REMINDER, 0) }
            reason(token, codec(key = "")) shouldBe Reason.UNKNOWN_KEY
        }

        it("같은 키로 서명했어도 용도가 다르면 WRONG_PURPOSE") {
            reason(forge("oauth-state:MEETING_PAUSED_REMINDER:$USER_ID:1792000000:0")) shouldBe Reason.WRONG_PURPOSE
        }

        it("정책 표에 없거나 끌 수 없는 종류면 UNKNOWN_KIND") {
            reason(forge("unsubscribe:NOPE:$USER_ID:1792000000:0")) shouldBe Reason.UNKNOWN_KIND
            reason(forge("unsubscribe:WORKSPACE_INVITATION:$USER_ID:1792000000:0")) shouldBe Reason.UNKNOWN_KIND
        }

        it("모양이 틀리면 MALFORMED") {
            reason("not-a-token") shouldBe Reason.MALFORMED
            reason(forge("unsubscribe:MEETING_PAUSED_REMINDER:$USER_ID:1792000000")) shouldBe Reason.MALFORMED
            reason(forge("unsubscribe:MEETING_PAUSED_REMINDER:$USER_ID:soon:0")) shouldBe Reason.MALFORMED
        }
    })
