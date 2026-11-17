package com.heymoa.diarization.infra.s3

import com.heymoa.diarization.application.MergedAudioSource
import com.heymoa.shared.infra.TranscriptionProperties
import org.springframework.stereotype.Component
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import java.io.InputStream

@Component
class S3MergedAudioSource(private val properties: TranscriptionProperties) : MergedAudioSource {
    private val client: S3Client by lazy {
        S3Client.builder().region(Region.of(properties.audio.region)).build()
    }

    override fun open(key: String): InputStream = client.getObject { it.bucket(properties.audio.bucket).key(key) }
}
