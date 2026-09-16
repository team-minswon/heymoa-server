package com.heymoa.common.presentation.api.validation

import io.hypersistence.tsid.TSID
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext

class TsidValidator : ConstraintValidator<Tsid, String> {
    override fun isValid(value: String?, context: ConstraintValidatorContext): Boolean =
        value == null || TSID.isValid(value)
}
