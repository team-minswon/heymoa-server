package com.realillust.common.infra.logging

import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.EnumerablePropertySource
import org.springframework.core.io.ClassPathResource
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

class LoggingResourceConfigurationTest {

    @Test
    fun `common jpa logging delegates sql output to loggers`() {
        val properties = loadYamlProperties("application.yml")

        properties["spring.jpa.show-sql"] shouldBe false
        properties["spring.jpa.properties.hibernate.format_sql"] shouldBe false
        properties["spring.jpa.properties.hibernate.highlight_sql"] shouldBe false
    }

    @Test
    fun `local profile enables readable sql logger output`() {
        val properties = loadYamlProperties("application-local.yml")

        properties["spring.jpa.properties.hibernate.format_sql"] shouldBe true
        properties["spring.jpa.properties.hibernate.highlight_sql"] shouldBe true
        properties["logging.level.com.realillust"] shouldBe "DEBUG"
        properties["logging.level.org.hibernate.SQL"] shouldBe "DEBUG"
        properties["logging.level.org.hibernate.orm.jdbc.bind"] shouldBe "TRACE"
    }

    @Test
    fun `prod profile keeps sql and bind logging quiet by default`() {
        val properties = loadYamlProperties("application-prod.yml")

        properties["spring.jpa.properties.hibernate.format_sql"] shouldBe false
        properties["spring.jpa.properties.hibernate.highlight_sql"] shouldBe false
        properties["logging.level.root"] shouldBe "INFO"
        properties["logging.level.com.realillust"] shouldBe "INFO"
        properties["logging.level.org.hibernate.SQL"] shouldBe "INFO"
        properties["logging.level.org.hibernate.orm.jdbc.bind"] shouldBe "INFO"
    }

    @Test
    fun `logback xml files are well formed`() {
        shouldNotThrowAny {
            loadLogbackXml()
            loadLogbackInclude("logback/logback-local.xml")
            loadLogbackInclude("logback/logback-prod.xml")
        }
    }

    @Test
    fun `logback defines local and prod profiles`() {
        val profiles = loadLogbackXml()
            .getElementsByTagName("springProfile")
            .asElements()
            .map { it.getAttribute("name") }

        profiles shouldContain "local"
        profiles shouldContain "prod"
    }

    @Test
    fun `logback entrypoint includes profile specific files`() {
        val includesByProfile = loadLogbackXml()
            .childElements("springProfile")
            .associate { profile ->
                profile.getAttribute("name") to profile.childElements("include")
                    .map { it.getAttribute("resource") }
            }

        includesByProfile["local"] shouldBe listOf("logback/logback-local.xml")
        includesByProfile["prod"] shouldBe listOf("logback/logback-prod.xml")
    }

    @Test
    fun `local profile only attaches console appender`() {
        val localProfile = loadLogbackInclude("logback/logback-local.xml")

        localProfile.appenderNames() shouldContain "CONSOLE"
        localProfile.appenderNames() shouldNotContain "APPLICATION_FILE"
        localProfile.appenderNames() shouldNotContain "ERROR_FILE"
        localProfile.rootAppenderRefs() shouldBe listOf("CONSOLE")
    }

    @Test
    fun `prod profile attaches console application file and error file appenders`() {
        val prodProfile = loadLogbackInclude("logback/logback-prod.xml")

        prodProfile.appenderNames() shouldContainAll listOf("CONSOLE", "APPLICATION_FILE", "ERROR_FILE")
        prodProfile.rootAppenderRefs() shouldBe listOf("CONSOLE", "APPLICATION_FILE", "ERROR_FILE")
    }

    @Test
    fun `prod file appenders use expected paths and error filter`() {
        val prodProfile = loadLogbackInclude("logback/logback-prod.xml")
        val applicationFile = prodProfile.appender("APPLICATION_FILE")
        val errorFile = prodProfile.appender("ERROR_FILE")

        applicationFile.childText("file") shouldBe "\${LOG_PATH}/application.log"
        errorFile.childText("file") shouldBe "\${LOG_PATH}/error.log"
        errorFile.descendantText("level") shouldBe "ERROR"
        errorFile.descendantText("onMatch") shouldBe "ACCEPT"
        errorFile.descendantText("onMismatch") shouldBe "DENY"
    }

    @Test
    fun `prod log pattern includes future correlation mdc fields`() {
        val prodProfile = loadLogbackInclude("logback/logback-prod.xml")
        val patterns = prodProfile.descendantTexts("pattern") + prodProfile
            .childElements("property")
            .map { it.getAttribute("value") }

        patterns.any { "%X{traceId:-}" in it } shouldBe true
        patterns.any { "%X{spanId:-}" in it } shouldBe true
        patterns.any { "%X{requestId:-}" in it } shouldBe true
    }

    private fun loadYamlProperties(resourceName: String): Map<String, Any?> {
        val resource = ClassPathResource(resourceName)
        val propertySources = YamlPropertySourceLoader().load(resourceName, resource)
        return propertySources
            .flatMap { propertySource ->
                (propertySource as EnumerablePropertySource<*>).propertyNames
                    .map { key -> key to propertySource.getProperty(key) }
            }
            .toMap()
    }

    private fun loadLogbackXml(): Element {
        return loadXml("logback-spring.xml")
    }

    private fun loadLogbackInclude(resourceName: String): Element {
        return loadXml(resourceName)
    }

    private fun loadXml(resourceName: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isIgnoringComments = true
        factory.isNamespaceAware = false
        val document = ClassPathResource(resourceName).inputStream.use { inputStream ->
            factory.newDocumentBuilder().parse(inputStream)
        }
        return document.documentElement
    }

    private fun Element.appenderNames(): List<String> =
        childElements("appender").map { it.getAttribute("name") }

    private fun Element.rootAppenderRefs(): List<String> =
        childElements("root")
            .single()
            .childElements("appender-ref")
            .map { it.getAttribute("ref") }

    private fun Element.appender(name: String): Element =
        childElements("appender").single { it.getAttribute("name") == name }

    private fun Element.childText(tagName: String): String =
        childElements(tagName).single().textContent.trim()

    private fun Element.descendantText(tagName: String): String =
        getElementsByTagName(tagName).asElements().single().textContent.trim()

    private fun Element.descendantTexts(tagName: String): List<String> =
        getElementsByTagName(tagName).asElements().map { it.textContent.trim() }

    private fun Element.childElements(tagName: String): List<Element> =
        childNodes.asElements().filter { it.tagName == tagName }

    private fun org.w3c.dom.NodeList.asElements(): List<Element> =
        (0 until length).mapNotNull { item(it) as? Element }
}
