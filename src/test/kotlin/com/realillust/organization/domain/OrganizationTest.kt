package com.realillust.organization.domain

import com.realillust.organization.application.exception.OrganizationInvalidNameException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class OrganizationTest :
    DescribeSpec({
        describe("Organization 도메인 모델") {
            it("이름을 수정 시 유효성을 검증하고 변경한다") {
                val org = Organization(publicId = "org_test", name = "Old Name")
                org.rename("New Name")
                org.name shouldBe "New Name"
            }
            it("이름이 빈 값이거나 255자를 초과하면 예외를 던진다") {
                val org = Organization(publicId = "org_test", name = "Old Name")
                shouldThrow<OrganizationInvalidNameException> {
                    org.rename(" ")
                }
                shouldThrow<OrganizationInvalidNameException> {
                    org.rename("a".repeat(256))
                }
            }
        }
    })
