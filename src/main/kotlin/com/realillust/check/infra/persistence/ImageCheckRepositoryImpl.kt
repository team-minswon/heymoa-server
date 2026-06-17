package com.realillust.check.infra.persistence

import com.realillust.check.application.ImageCheckRepository
import org.springframework.stereotype.Repository

@Repository
class ImageCheckRepositoryImpl(
    private val imageCheckJpaRepository: ImageCheckJpaRepository
) : ImageCheckRepository
