package com.heymoa.analysis.application

import com.heymoa.proposal.application.dto.AnalysisCandidateLedger
import com.heymoa.proposal.application.dto.AnalysisCandidateLedgerEntry
import org.springframework.stereotype.Component
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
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
