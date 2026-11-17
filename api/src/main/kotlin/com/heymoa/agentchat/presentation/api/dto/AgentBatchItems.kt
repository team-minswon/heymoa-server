package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.shared.infra.AgentBatchWriteProperties
import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [AgentBatchItemsValidator::class])
annotation class AgentBatchItems(
    val message: String = "{heymoa.AgentBatchItems.message}",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class AgentBatchItemsValidator(private val properties: AgentBatchWriteProperties) :
    ConstraintValidator<AgentBatchItems, Collection<*>> {
    override fun isValid(value: Collection<*>?, context: ConstraintValidatorContext): Boolean =
        value == null || value.size in 1..properties.maxItems
}
