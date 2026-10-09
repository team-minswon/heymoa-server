package com.heymoa.common.presentation.api.validation

import io.mockk.mockk
import jakarta.validation.ConstraintValidatorContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class DbInstantValidatorTest {
    private val validator = DbInstantValidator()
    private val context = mockk<ConstraintValidatorContext>()

    private fun valid(value: String?) = validator.isValid(value?.let(Instant::parse), context)

    @Test
    fun `마이크로초 정밀도 상한까지 통과하고 그다음 초는 거절한다`() {
        assertThat(valid("9999-12-31T23:59:59.999999Z")).isTrue()
        assertThat(valid("9999-12-31T23:59:59.000001Z")).isTrue()
        assertThat(valid("+10000-01-01T00:00:00Z")).isFalse()
    }

    @Test
    fun `하한 바로 앞은 거절하고 null 은 통과한다`() {
        assertThat(valid("1970-01-01T00:00:00Z")).isTrue()
        assertThat(valid("1969-12-31T23:59:59.999999Z")).isFalse()
        assertThat(valid(null)).isTrue()
    }
}
