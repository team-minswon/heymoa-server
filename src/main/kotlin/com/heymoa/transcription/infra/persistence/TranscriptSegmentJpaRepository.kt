package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.data.jpa.repository.JpaRepository

interface TranscriptSegmentJpaRepository : JpaRepository<TranscriptSegment, String>
