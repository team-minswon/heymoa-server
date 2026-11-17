package com.heymoa.agentchat.domain

data class ApprovalCard(
    val title: String,
    val target: String? = null,
    val warning: String? = null,
    val fields: List<Field>,
    val body: Body? = null,
    val items: List<Item>? = null,
) {
    data class Field(
        val label: String,
        val value: String? = null,
        val before: String? = null,
        val after: String? = null,
        val added: List<String>? = null,
        val removed: List<String>? = null,
        val kept: List<String>? = null,
    )

    data class Item(val title: String, val target: String? = null, val fields: List<Field>)

    data class Body(val label: String, val text: String)
}
