package com.realillust.check.application

import org.springframework.stereotype.Service

@Service
class CheckService(
    private val imageCheckRepository: ImageCheckRepository,
    private val imageCheckDao: ImageCheckDao
)
