package com.heymoa.analysis.infra.persistence

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.AnalysisCandidateLedgerSnapshotRepository
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedger
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

@Repository
class AnalysisCandidateLedgerSnapshotRepositoryImpl(
    private val jdbcTemplate: JdbcTemplate,
    private val objectMapper: ObjectMapper,
) : AnalysisCandidateLedgerSnapshotRepository {
    override fun findByAnalysisId(analysisId: String): AnalysisCandidateLedger? = jdbcTemplate.query(
        "SELECT payload FROM analysis_request_candidate_ledgers WHERE analysis_id = ?",
        { rs, _ -> objectMapper.readValue(rs.getString("payload"), AnalysisCandidateLedger::class.java) },
        analysisId,
    ).firstOrNull()

    override fun saveFirstAndGet(analysisId: String, ledger: AnalysisCandidateLedger): AnalysisCandidateLedger {
        jdbcTemplate.update(
            """
            INSERT INTO analysis_request_candidate_ledgers
                (analysis_id, snapshot_key, payload, created_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT (analysis_id) DO NOTHING
            """.trimIndent(),
            analysisId,
            ledger.snapshotKey,
            objectMapper.writeValueAsString(ledger),
            Timestamp.from(Instant.now()),
        )
        return requireNotNull(findByAnalysisId(analysisId))
    }
}
