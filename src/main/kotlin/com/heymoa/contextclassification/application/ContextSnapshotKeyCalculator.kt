package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.text.Normalizer

@Component
class ContextSnapshotKeyCalculator(
    private val objectMapper: JsonMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .build(),
) {
    operator fun invoke(material: ContextClassificationSnapshotMaterial): String {
        val hashMaterial = linkedMapOf(
            "afterSequence" to material.afterSequence,
            "batch" to material.batch,
            "boundarySequence" to material.boundarySequence,
            "candidateHeads" to material.candidateHeads.sortedBy { it.candidateId },
            "contextWindow" to material.contextWindow,
            "meetingEnded" to material.meetingEnded,
            "noteId" to material.noteId,
            "schemaVersion" to material.schemaVersion,
            "toSequence" to material.toSequence,
        )
        val normalized = Normalizer.normalize(objectMapper.writeValueAsString(hashMaterial), Normalizer.Form.NFC)
        return MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
