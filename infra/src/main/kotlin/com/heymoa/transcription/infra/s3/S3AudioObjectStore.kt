package com.heymoa.transcription.infra.s3

import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.infra.TranscriptionProperties
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.model.ObjectIdentifier
import software.amazon.awssdk.services.s3.model.S3Exception
import java.time.Duration

@Component
class S3AudioObjectStore(private val bucket: String, private val client: S3Client?) : AudioObjectStore {
    private val log = LoggerFactory.getLogger(javaClass)

    @Autowired
    constructor(properties: TranscriptionProperties) : this(properties.audio.bucket, clientFor(properties))

    override val enabled: Boolean = bucket.isNotBlank()

    init {
        if (!enabled) log.info("오디오 S3 적재 건너뜀: reason=bucket_empty")
    }

    @PreDestroy
    fun close() {
        client?.close()
    }

    override fun put(
        key: String,
        audio: ByteArray,
        checksum: String,
        metadata: Map<String, String>,
    ): AudioObjectStore.PutOutcome {
        val s3 = requireNotNull(client) { "적재가 꺼진 상태에서 오디오 오브젝트를 올릴 수 없습니다." }
        return try {
            s3.putObject(
                { request ->
                    request.bucket(bucket)
                        .key(key)
                        .contentType(PCM_CONTENT_TYPE)
                        // 조건부 쓰기입니다. 이미 있으면 S3 가 412 로 튕깁니다
                        .ifNoneMatch("*")
                        .metadata(metadata + (AudioObjectStore.CHECKSUM_METADATA_KEY to checksum))
                },
                RequestBody.fromBytes(audio),
            )
            AudioObjectStore.PutOutcome.STORED
        } catch (exception: S3Exception) {
            if (exception.statusCode() != HTTP_PRECONDITION_FAILED) throw exception
            if (storedChecksum(s3, key) == checksum) {
                AudioObjectStore.PutOutcome.ALREADY_STORED
            } else {
                AudioObjectStore.PutOutcome.CONFLICT
            }
        }
    }

    override fun list(prefix: String): List<AudioObjectStore.Listed> {
        val s3 = requireNotNull(client) { "적재가 꺼진 상태에서 오디오 오브젝트를 나열할 수 없습니다." }
        return s3.listObjectsV2Paginator { it.bucket(bucket).prefix(prefix) }
            .contents()
            .map { AudioObjectStore.Listed(it.key(), it.size()) }
    }

    override fun metadata(key: String): Map<String, String>? {
        val s3 = requireNotNull(client) { "적재가 꺼진 상태에서 오디오 오브젝트를 조회할 수 없습니다." }
        return try {
            s3.headObject { it.bucket(bucket).key(key) }.metadata()
        } catch (_: NoSuchKeyException) {
            null
        }
    }

    override fun delete(keys: List<String>) {
        if (keys.isEmpty()) return
        require(keys.size <= AudioObjectStore.MAX_DELETE_BATCH) { "한 번에 지울 수 있는 수를 넘었습니다: ${keys.size}" }
        val s3 = requireNotNull(client) { "적재가 꺼진 상태에서 오디오 오브젝트를 지울 수 없습니다." }
        val response = s3.deleteObjects { request ->
            request.bucket(bucket).delete {
                it.objects(keys.map { key -> ObjectIdentifier.builder().key(key).build() }).quiet(true)
            }
        }
        // DeleteObjects 는 키 하나가 실패해도 200 입니다. 결과를 안 보면 남은 것을 모른 채 성공으로 칩니다
        check(response.errors().isEmpty()) {
            val first = response.errors().first()
            "오디오 오브젝트 삭제 실패: failed=${response.errors().size}, code=${first.code()}, key=${first.key()}"
        }
    }

    private fun storedChecksum(s3: S3Client, key: String): String? = try {
        s3.headObject { it.bucket(bucket).key(key) }.metadata()[AudioObjectStore.CHECKSUM_METADATA_KEY]
    } catch (exception: NoSuchKeyException) {
        log.warn("오디오 오브젝트 412 뒤 조회 실패: key={}, exception={}", key, exception.javaClass.simpleName)
        null
    }

    companion object {
        private fun clientFor(properties: TranscriptionProperties): S3Client? {
            if (properties.audio.bucket.isBlank()) return null
            return S3Client.builder()
                .region(Region.of(properties.audio.region))
                .overrideConfiguration { config ->
                    config.apiCallAttemptTimeout(Duration.ofSeconds(5))
                        .apiCallTimeout(Duration.ofSeconds(15))
                }
                .build()
        }

        private const val PCM_CONTENT_TYPE = "audio/L16"
        private const val HTTP_PRECONDITION_FAILED = 412
    }
}
