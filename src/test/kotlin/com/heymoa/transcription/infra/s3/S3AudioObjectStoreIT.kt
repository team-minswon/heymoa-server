package com.heymoa.transcription.infra.s3

import com.heymoa.support.sqs.MiniStackContainer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client

/**
 * 실제 소켓으로 S3 삭제를 본다. `DeleteObjects` 는 키 하나가 실패해도 **200 을 준다** -- 목으로는
 * 그 모양을 못 본다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class S3AudioObjectStoreIT {
    private val client: S3Client = S3Client.builder()
        .region(Region.AP_NORTHEAST_2)
        .endpointOverride(MiniStackContainer.endpoint)
        .forcePathStyle(true)
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
        .build()

    @AfterAll
    fun tearDown() = client.close()

    @Test
    fun `목록이 1,000개를 넘어도 다 나오고 지운 것은 사라진다`() {
        val store = storeOn("purge-list")
        val keys = (1..1_001).map { "notes/N/sessions/s/$it.pcm" }
        keys.forEach { key ->
            client.putObject({ it.bucket("purge-list").key(key) }, RequestBody.fromBytes(byteArrayOf(1)))
        }

        val listed = store.list("notes/N/").map { it.key }
        assertThat(listed).hasSize(1_001)

        store.delete(listed.take(1_000))
        store.delete(listed.drop(1_000))

        assertThat(store.list("notes/N/")).isEmpty()
    }

    @Test
    fun `없는 버킷이면 던진다`() {
        assertThatThrownBy { S3AudioObjectStore("no-such-bucket", client).delete(listOf("notes/N/a.pcm")) }
            .isInstanceOf(Exception::class.java)
    }

    private fun storeOn(bucket: String): S3AudioObjectStore {
        client.createBucket { it.bucket(bucket) }
        return S3AudioObjectStore(bucket, client)
    }
}
