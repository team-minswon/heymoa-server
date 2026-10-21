package com.heymoa.user.application

import com.heymoa.shared.infra.ConsentProperties
import com.heymoa.user.application.exception.ConsentVersionOutdatedException
import com.heymoa.user.domain.ConsentDocumentType.PRIVACY
import com.heymoa.user.domain.ConsentDocumentType.TERMS
import com.heymoa.user.domain.ConsentVersion
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

private const val USER_ID = "0HZX2K7M9Q4AA"

class RecordConsentServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-10-21T10:00:00Z")
        val properties = ConsentProperties(privacyVersion = "p2", termsVersion = "t1")
        val repository = mockk<UserConsentRepository>()
        val service = RecordConsentService(repository, properties, Clock.fixed(now, ZoneOffset.UTC))

        beforeEach { every { repository.insertIfAbsent(any(), any(), any()) } returns 1 }

        describe("동의를 기록하면") {
            it("지금 버전이면 문서마다 한 번씩 넣는다") {
                service(
                    USER_ID,
                    listOf(ConsentVersion(PRIVACY, "p2"), ConsentVersion(TERMS, "t1"), ConsentVersion(TERMS, "t1")),
                )

                verify(exactly = 1) { repository.insertIfAbsent(USER_ID, ConsentVersion(PRIVACY, "p2"), now) }
                verify(exactly = 1) { repository.insertIfAbsent(USER_ID, ConsentVersion(TERMS, "t1"), now) }
            }

            it("하나라도 옛 버전이면 아무것도 넣지 않고 거절한다") {
                val blocked = mockk<UserConsentRepository>()
                val strict = RecordConsentService(blocked, properties, Clock.fixed(now, ZoneOffset.UTC))

                shouldThrow<ConsentVersionOutdatedException> {
                    strict(USER_ID, listOf(ConsentVersion(TERMS, "t1"), ConsentVersion(PRIVACY, "p1")))
                }
                verify(exactly = 0) { blocked.insertIfAbsent(any(), any(), any()) }
            }
        }
    })
