package com.heymoa.transcription.infra.s3

import com.heymoa.transcription.application.AudioObjectStore
import com.heymoa.transcription.infra.TranscriptionProperties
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

/**
 * 버킷 이름이 비어 있으면 client 를 아예 안 만든다. 로컬 기본값이 그렇다 — 개발 중에
 * 운영 버킷으로 오디오가 새는 것보다 안 남는 쪽이 낫다.
 *
 * 조건부 빈으로 가르지 않는다. 빈이 없는 것과 꺼진 것을 둘 다 다루면 호출부가 `null` 검사와
 * `enabled` 검사를 함께 하게 되고, 그 둘이 어긋나는 조합이 생긴다.
 */
@Component
class S3AudioObjectStore internal constructor(private val bucket: String, private val client: S3Client?) :
    AudioObjectStore {
    @Autowired
    constructor(properties: TranscriptionProperties) : this(properties.audio.bucket, clientFor(properties))

    override val enabled: Boolean = bucket.isNotBlank()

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
                        // 조건부 쓰기. 이미 있으면 412 로 튕긴다
                        .ifNoneMatch("*")
                        .metadata(metadata + (AudioObjectStore.CHECKSUM_METADATA_KEY to checksum))
                },
                RequestBody.fromBytes(audio),
            )
            AudioObjectStore.PutOutcome.STORED
        } catch (exception: S3Exception) {
            if (exception.statusCode() != HTTP_PRECONDITION_FAILED) throw exception
            // 여기 오는 정상 경로는 재시도뿐이다. 내용까지 같은지 확인하고 나서야 성공으로 친다 —
            // 「있으니 됐다」로 넘기면 다른 바이트가 그 자리에 있는 상태를 못 본다.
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
        // 키 하나가 실패해도 응답은 200 이다. 안 보면 남은 것을 모른 채 성공으로 친다
        check(response.errors().isEmpty()) {
            val first = response.errors().first()
            "오디오 오브젝트 삭제 실패: failed=${response.errors().size}, code=${first.code()}, key=${first.key()}"
        }
    }

    private fun storedChecksum(s3: S3Client, key: String): String? = try {
        s3.headObject { it.bucket(bucket).key(key) }.metadata()[AudioObjectStore.CHECKSUM_METADATA_KEY]
    } catch (exception: NoSuchKeyException) {
        // 412 를 받고 곧바로 조회했는데 없다 — 그 사이에 지워졌다. 다른 내용으로 친다.
        log.warn("오디오 오브젝트 412 뒤 조회 실패: key={}, exception={}", key, exception.javaClass.simpleName)
        null
    }

    companion object {
        private val log = LoggerFactory.getLogger(S3AudioObjectStore::class.java)

        private fun clientFor(properties: TranscriptionProperties): S3Client? {
            if (properties.audio.bucket.isBlank()) {
                log.info("오디오 S3 적재 꺼짐 — transcription.audio.bucket 이 비어 있습니다.")
                return null
            }
            return S3Client.builder()
                .region(Region.of(properties.audio.region))
                // 자격 증명은 SDK 기본 체인에 맡긴다. 액세스 키를 만들지 않는다.
                // 상한을 박는다. S3 가 응답을 안 주면 STOMP inbound thread 가 붙잡히고, 그 스레드는
                // 다른 세션의 오디오도 나른다.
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
