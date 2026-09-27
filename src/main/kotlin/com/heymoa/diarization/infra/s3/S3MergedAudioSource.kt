package com.heymoa.diarization.infra.s3

import com.heymoa.diarization.application.MergedAudioSource
import com.heymoa.transcription.infra.TranscriptionProperties
import org.springframework.stereotype.Component
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import java.io.InputStream

/**
 * 조각을 S3 에서 읽는다 (APP-419).
 *
 * 쓰는 쪽(`S3AudioObjectStore`)과 client 를 공유하지 않는다 — 그쪽은 적재가 꺼진 환경에서
 * **client 를 아예 안 만드는** 것이 계약이고, 여기는 적재가 켜진 회의만 조립하므로
 * 그 분기를 물려받을 이유가 없다.
 */
@Component
class S3MergedAudioSource(private val properties: TranscriptionProperties) : MergedAudioSource {
    private val client: S3Client by lazy {
        S3Client.builder().region(Region.of(properties.audio.region)).build()
    }

    /**
     * **스트림을 그대로 돌려준다.** 힙에 얼마나 올릴지는 조립기가 창 크기(`assemble-prefetch`)로 정한다.
     * 그 창이 이 client 의 연결 풀 기본 상한(50)을 넘지 않게 설정이 막는다.
     */
    override fun open(key: String): InputStream = client.getObject { it.bucket(properties.audio.bucket).key(key) }
}
