package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.shared.infra.AgentBatchWriteProperties
import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * 에이전트 일괄 쓰기의 항목 목록. 하나 이상이고 [AgentBatchWriteProperties.maxItems] 이하입니다. 상한은 설정 한 곳에 두므로
 * 표준 `@Size` 로는 못 쓰고, 검증기가 설정을 주입받습니다(Spring 이 검증기를 빈처럼 만듭니다).
 */
@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [AgentBatchItemsValidator::class])
annotation class AgentBatchItems(
    val message: String = "항목은 1개 이상, 한 번에 보낼 수 있는 수 이하여야 합니다.",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class AgentBatchItemsValidator(private val properties: AgentBatchWriteProperties) :
    ConstraintValidator<AgentBatchItems, Collection<*>> {
    override fun isValid(value: Collection<*>?, context: ConstraintValidatorContext): Boolean =
        value == null || value.size in 1..properties.maxItems
}
