package com.heymoa.user.application

import com.heymoa.shared.infra.ConsentProperties
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.heymoa.user.domain.ConsentDocumentType.PRIVACY
import com.heymoa.user.domain.ConsentDocumentType.TERMS
import com.heymoa.user.domain.ConsentStatus
import com.heymoa.user.domain.ConsentVersion
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

private const val USER_ID = "0HZX2K7M9Q4AA"

class GetCurrentUserInfoServiceTest :
    DescribeSpec({
        val dao = mockk<UserDao>()
        val consents = mockk<UserConsentRepository>()
        val service =
            GetCurrentUserInfoService(dao, consents, ConsentProperties(privacyVersion = "p2", termsVersion = "t1"))

        every { dao.findCurrentUserInfo(USER_ID) } returns
            CurrentUserInfoProjection(USER_ID, "이름", "a@example.com", null)

        it("옛 버전에만 동의했으면 그 문서는 다시 동의해야 한다") {
            every { consents.findAgreed(USER_ID) } returns
                setOf(ConsentVersion(PRIVACY, "p1"), ConsentVersion(TERMS, "t1"))

            service(USER_ID).consents shouldBe
                listOf(ConsentStatus(PRIVACY, "p2", false), ConsentStatus(TERMS, "t1", true))
        }
    })
