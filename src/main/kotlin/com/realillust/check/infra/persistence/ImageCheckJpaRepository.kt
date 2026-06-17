package com.realillust.check.infra.persistence

import com.realillust.check.domain.ImageCheck
import org.springframework.data.jpa.repository.JpaRepository

interface ImageCheckJpaRepository : JpaRepository<ImageCheck, Long>
