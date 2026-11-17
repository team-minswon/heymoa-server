package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationTurn

interface DiarizationTurnRepository {
    fun saveAll(turns: List<DiarizationTurn>): List<DiarizationTurn>

    fun countByJobId(diarizationJobId: String): Long

    fun findAllByJobId(diarizationJobId: String): List<DiarizationTurn>
}
