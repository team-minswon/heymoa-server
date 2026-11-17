package com.heymoa.common.infra.http

import org.springframework.boot.restclient.RestClientCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

@Configuration
class OutboundHttpLoggingConfig {
    @Bean
    fun outboundHttpLoggingCustomizer(interceptor: OutboundHttpLoggingInterceptor): RestClientCustomizer =
        RestClientCustomizer { builder: RestClient.Builder ->
            builder.requestInterceptor(interceptor)
        }
}
