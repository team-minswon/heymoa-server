package com.realillust.organization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.string.shouldHaveLength
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldStartWith

class OrganizationPublicIdGeneratorTest :
    DescribeSpec({
        describe("조직 public id 생성") {
            it("조직 접두사와 10자리 접미사로 만든다") {
                val generator = OrganizationPublicIdGenerator()

                val publicId = generator.generate()

                publicId shouldStartWith "org_"
                publicId shouldHaveLength 14
                publicId.removePrefix("org_") shouldMatch "[A-Za-z0-9]+"
            }
        }
    })
