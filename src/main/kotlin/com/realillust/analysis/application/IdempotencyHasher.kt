package com.realillust.analysis.application

import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import java.security.MessageDigest

object IdempotencyHasher {
    fun hash(node: JsonNode): String {
        val canonicalJson = canonicalize(node)
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(canonicalJson.toByteArray(Charsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }

    private fun canonicalize(node: JsonNode): String {
        return when (node) {
            is ObjectNode -> {
                node.properties().asSequence()
                    .sortedBy { it.key }
                    .map { "\"${it.key}\":${canonicalize(it.value)}" }
                    .joinToString(separator = ",", prefix = "{", postfix = "}")
            }
            is ArrayNode -> {
                node.asSequence()
                    .map { canonicalize(it) }
                    .joinToString(separator = ",", prefix = "[", postfix = "]")
            }
            else -> node.toString()
        }
    }
}
