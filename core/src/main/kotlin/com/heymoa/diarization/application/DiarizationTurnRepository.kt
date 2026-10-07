package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationTurn

interface DiarizationTurnRepository {
    fun saveAll(turns: List<DiarizationTurn>): List<DiarizationTurn>

    fun countByJobId(diarizationJobId: String): Long

    /** 그 잡이 만든 turn 전부. 회의 축 순서다 — 겹침 계산이 이 순서로 훑는다. */
    fun findAllByJobId(diarizationJobId: String): List<DiarizationTurn>
}
