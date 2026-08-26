package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedger
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedgerEntry
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.text.Normalizer

@Component
class AnalysisCandidateLedgerSnapshotFactory(
    private val objectMapper: JsonMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .build(),
) {
    operator fun invoke(noteId: String, candidates: List<AnalysisCandidateLedgerEntry>): AnalysisCandidateLedger {
        val material = mapOf("noteId" to noteId, "candidates" to candidates)
        val normalized = Normalizer.normalize(objectMapper.writeValueAsString(material), Normalizer.Form.NFC)
        val snapshotKey = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return AnalysisCandidateLedger(snapshotKey, candidates)
    }
}
