package com.heymoa.support.fixture

import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 확정 발화를 저장하고 읽는 자리다(APP-954). 발화 모델은 JPA 를 모르므로 Spring Data 저장소를 직접
 * 부르지 않고 포트(`TranscriptSegmentRepository`)를 거친다 — 포트에 없는 목록·개수 조회만 영속 저장소를 쓴다.
 *
 * **`save`·`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않으니 저장 뒤에 id 가 필요하면 반환값을 쓴다.
 */
@Component
class TranscriptSegmentStore(
    private val segmentRepository: TranscriptSegmentRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
) {
    fun save(segment: TranscriptSegment): TranscriptSegment = segmentRepository.save(segment)

    fun saveAndFlush(segment: TranscriptSegment): TranscriptSegment =
        segmentRepository.save(segment).also { segmentJpaRepository.flush() }

    fun findById(id: String): Optional<TranscriptSegment> = segmentJpaRepository.findById(id).map { it.toDomain() }

    fun existsById(id: String): Boolean = segmentJpaRepository.existsById(id)

    fun findAll(): List<TranscriptSegment> = segmentJpaRepository.findAll().map { it.toDomain() }

    fun count(): Long = segmentJpaRepository.count()
}
