package com.realillust.inspection.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InspectionPublicIdGeneratorTest {

    @Test
    fun `inspection public id는 insp prefix를 사용한다`() {
        val generator = InspectionPublicIdGenerator()

        val publicId = generator.generate()

        assertThat(publicId).startsWith("insp_")
        assertThat(publicId.length).isGreaterThan(10)
    }
}
