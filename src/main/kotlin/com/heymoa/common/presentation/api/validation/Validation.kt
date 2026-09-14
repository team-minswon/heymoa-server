package com.heymoa.common.presentation.api.validation

import jakarta.validation.Validator

/**
 * `@Valid` 가 안 걸리는 경로(원문 String 으로 받는 AI 결과)에서 같은 validator 단을 돌려 깨진 속성 경로를 돌려줍니다.
 * `@AssertTrue` 메서드는 `is` 를 뗀 이름이 경로입니다. 값은 담지 않습니다.
 */
fun Validator.violatedPaths(target: Any): List<String> =
    validate(target).map { it.propertyPath.toString() }.distinct().sorted()
