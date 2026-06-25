package com.realillust.observability

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.nio.file.Files
import java.nio.file.Path

class ObservabilityLoggingConfigTest :
    StringSpec({
        val projectRoot = Path.of("").toAbsolutePath()

        "prod logback outputs JSON logs with service environment and trace correlation fields" {
            val logbackProd = Files.readString(projectRoot.resolve("src/main/resources/logback/logback-prod.xml"))

            logbackProd shouldContain "net.logstash.logback.encoder.LogstashEncoder"
            logbackProd shouldContain "service_name"
            logbackProd shouldContain "deployment_environment"
            logbackProd shouldContain "<includeMdcKeyName>trace_id</includeMdcKeyName>"
            logbackProd shouldContain "<includeMdcKeyName>span_id</includeMdcKeyName>"
            logbackProd shouldNotContain "requestId"
        }

        "alloy parses Docker JSON log lines and extracts application JSON fields" {
            val alloyConfig = Files.readString(projectRoot.resolve("deploy/app/alloy/config.alloy"))

            alloyConfig shouldContain "stage.docker"
            alloyConfig shouldContain "stage.json"
            alloyConfig shouldContain "level"
            alloyConfig shouldContain "service_name"
            alloyConfig shouldContain "deployment_environment"
            alloyConfig shouldContain "logger_name"
            alloyConfig shouldContain "thread_name"
            alloyConfig shouldContain "trace_id"
            alloyConfig shouldContain "span_id"
            alloyConfig shouldNotContain "requestId"
        }

        "prod exposes prometheus metrics with application tag and bounded http request histogram" {
            val applicationProd = Files.readString(projectRoot.resolve("src/main/resources/application-prod.yml"))

            applicationProd shouldContain "include: health,prometheus"
            applicationProd shouldContain "application: realillust-server"
            applicationProd shouldContain "http.server.requests: true"
            applicationProd shouldContain "minimum-expected-value:"
            applicationProd shouldContain "http.server.requests: 5ms"
            applicationProd shouldContain "maximum-expected-value:"
            applicationProd shouldContain "http.server.requests: 1s"
        }

        "grafana provisions realillust dashboards with existing datasource uids" {
            val compose = Files.readString(projectRoot.resolve("deploy/monitoring/compose.yml"))
            val provider =
                Files.readString(
                    projectRoot.resolve("deploy/monitoring/grafana/provisioning/dashboards/dashboards.yml"),
                )
            val apiDashboard =
                Files.readString(
                    projectRoot.resolve("deploy/monitoring/grafana/dashboards/realillust/api-server-overview.json"),
                )
            val postgresDashboard =
                Files.readString(
                    projectRoot.resolve("deploy/monitoring/grafana/dashboards/realillust/postgres-overview.json"),
                )

            compose shouldContain "./grafana/dashboards:/var/lib/grafana/dashboards:ro"
            provider shouldContain "path: /var/lib/grafana/dashboards/realillust"
            apiDashboard shouldContain "\"uid\": \"realillust-api-overview\""
            apiDashboard shouldContain "\"uid\": \"prometheus\""
            apiDashboard shouldContain "\"uid\": \"loki\""
            apiDashboard shouldContain "HTTP 오류 처리량"
            apiDashboard shouldContain "HikariCP 사용률"
            apiDashboard shouldContain "JVM GC pause max"
            apiDashboard shouldContain "JVM 스레드"
            postgresDashboard shouldContain "\"uid\": \"realillust-postgres-overview\""
            postgresDashboard shouldContain "\"uid\": \"prometheus\""
            postgresDashboard shouldContain "최대 연결 사용률"
            postgresDashboard shouldContain "Deadlock 발생률"
            postgresDashboard shouldContain "Lock 수"
            Files.exists(
                projectRoot.resolve("deploy/monitoring/grafana/provisioning/datasources/datasources.yml"),
            ) shouldBe true
        }
    })
