package com.heymoa.diarization.infra.s3

import com.heymoa.diarization.application.MergedAudioStore
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.nio.file.Path
import java.time.Duration

@Component
class S3MergedAudioStore(private val properties: TranscriptionProperties) : MergedAudioStore {
    private val log = LoggerFactory.getLogger(javaClass)

    private val client: S3Client by lazy {
        S3Client.builder().region(Region.of(properties.audio.region)).build()
    }

    private val presigner: S3Presigner by lazy {
        S3Presigner.builder().region(Region.of(properties.audio.region)).build()
    }

    /**
     * 조건부 PUT 을 **안 쓴다.** 조각과 달리 합본은 재시도가 같은 키에 다시 쓰는 것이 정상이다 —
     * 조립을 처음부터 다시 하는 것이 재개 경로이고, 입력이 불변이라 내용도 같다.
     */
    override fun upload(key: String, file: Path): String {
        client.putObject({ it.bucket(properties.audio.bucket).key(key).contentType(FLAC_CONTENT_TYPE) }, file)
        log.info("합본 업로드 완료: key={}", key)
        return key
    }

    override fun presignedGetUrl(key: String, ttl: Duration): String = presigner.presignGetObject { request ->
        request.signatureDuration(ttl)
            .getObjectRequest(GetObjectRequest.builder().bucket(properties.audio.bucket).key(key).build())
    }.url().toExternalForm()

    override fun delete(key: String) {
        client.deleteObject { it.bucket(properties.audio.bucket).key(key) }
    }

    private companion object {
        const val FLAC_CONTENT_TYPE = "audio/flac"
    }
}
