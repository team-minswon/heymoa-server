package com.heymoa.shared.application

data class FieldPatch<T>(val field: String, val value: T, val before: T) {
    fun overwritten(current: T): String? = field.takeIf { current != before }
}

data class Patched<T>(val result: T, val overwritten: List<String>)
