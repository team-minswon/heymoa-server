package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.data.jpa.repository.JpaRepository

interface TranscriptionSessionJpaRepository : JpaRepository<TranscriptionSession, String>
