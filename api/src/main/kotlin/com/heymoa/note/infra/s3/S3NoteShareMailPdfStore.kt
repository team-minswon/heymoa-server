package com.heymoa.note.infra.s3

import com.heymoa.note.application.NoteShareMailPdfStore
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.shared.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import java.time.Duration

/**
 * 공유 메일 PDF 를 오디오 버킷의 `share-mails/` 접두어에 둡니다. 버킷을 새로 만들지 않고 권한(`heymoa-s3-audio`)과 암호화
 * 설정을 그대로 씁니다. `notes/{noteId}/` 밖에 두는 이유는 30일 만료를 **접두어 수명 주기 규칙** 하나로 걸기 위해서입니다
 * (`deploy/app/README.md`). 회의 삭제는 해당 노트 접두어의 PDF도 지웁니다.
 *
 * 버킷이 비어 있는 환경(로컬)에서는 올리다 실패합니다. 이 기능은 S3 가 있어야 돕니다.
 */
@Component
class S3NoteShareMailPdfStore(private val properties: TranscriptionProperties) : NoteShareMailPdfStore {
    private val log = LoggerFactory.getLogger(javaClass)

    private val bucket get() = properties.audio.bucket

    private val client: S3Client by lazy {
        S3Client.builder()
            .region(Region.of(properties.audio.region))
            // 상한을 박는다. 요청 스레드가 올리는 동안 기다리므로 S3 가 응답을 안 주면 그 요청이 붙잡힌다
            .overrideConfiguration { config ->
                config.apiCallAttemptTimeout(Duration.ofSeconds(10))
                    .apiCallTimeout(Duration.ofSeconds(30))
            }
            .build()
    }

    override fun put(key: String, content: ByteArray) {
        check(bucket.isNotBlank()) { "버킷이 없어 공유 메일 PDF 를 올릴 수 없습니다." }
        val startedAt = System.currentTimeMillis()
        client.putObject(
            { it.bucket(bucket).key(key).contentType(NoteShareMail.PDF_CONTENT_TYPE) },
            RequestBody.fromBytes(content),
        )
        log.info(
            "공유 메일 PDF 업로드 완료: objectKey={}, fileBytes={}, elapsedMs={}",
            key,
            content.size,
            System.currentTimeMillis() - startedAt,
        )
    }

    override fun delete(key: String) {
        client.deleteObject { it.bucket(bucket).key(key) }
    }

    override fun get(key: String): ByteArray? = try {
        client.getObjectAsBytes { it.bucket(bucket).key(key) }.asByteArray()
    } catch (_: NoSuchKeyException) {
        null
    }
}
