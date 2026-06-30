package com.realillust.analysis.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AnalysisPublicIdGeneratorTest {

    @Test
    fun `analysis public id는 UUID를 사용한다`() {
        val generator = AnalysisPublicIdGenerator()

        val publicId = generator.generate()

        assertThat(publicId.toString()).hasSize(36)
    }
}
