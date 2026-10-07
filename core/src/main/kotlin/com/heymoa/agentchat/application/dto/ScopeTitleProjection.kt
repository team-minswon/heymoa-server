package com.heymoa.agentchat.application.dto

import com.querydsl.core.annotations.QueryProjection

data class ScopeTitleProjection @QueryProjection constructor(val id: String, val title: String)
