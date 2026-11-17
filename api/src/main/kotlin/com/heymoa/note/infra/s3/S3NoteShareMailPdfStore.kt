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

/** `notes/{noteId}/` 밖 `share-mails/` 에 두는 것은 30일 만료를 S3 접두어 수명 주기 규칙 하나로 걸기 위해서입니다(`deploy/app/README.md`). */
@Component
class S3NoteShareMailPdfStore(private val properties: TranscriptionProperties) : NoteShareMailPdfStore {
    private val log = LoggerFactory.getLogger(javaClass)

    private val bucket get() = properties.audio.bucket

    private val client: S3Client by lazy {
        S3Client.builder()
            .region(Region.of(properties.audio.region))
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
