package com.heymoa.config

import com.heymoa.support.AbstractIntegrationTest
import io.awspring.cloud.sqs.annotation.SqsListener
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.context.annotation.Conditional
import org.springframework.context.event.ApplicationListenerMethodAdapter
import org.springframework.context.event.EventListener
import org.springframework.context.support.AbstractApplicationContext
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.task.TaskExecutor
import org.springframework.core.type.classreading.MetadataReader
import org.springframework.messaging.handler.annotation.MessageMapping
import org.springframework.messaging.simp.annotation.SubscribeMapping
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.annotation.Async
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.annotation.Schedules
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.util.ClassUtils
import org.springframework.util.CustomizableThreadCreator
import org.springframework.util.ReflectionUtils
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.Executor
import org.springframework.context.annotation.Bean as BeanAnnotation
import org.springframework.core.type.filter.AnnotationTypeFilter as ComponentFilter

/**
 * 기동한 서버 컨텍스트의 인벤토리를 `build/baseline/inventory.txt` 로 쓴다. 이동 전·후 파일을 맞대
 * 빈·엔드포인트·스케줄 작업·리스너가 조용히 빠졌는지 판정하는 기준이다(비교는 `inventory.sh`).
 *
 * 컨텍스트는 `AbstractIntegrationTest` 의 한 벌을 그대로 쓴다. 검사 프로파일에는 `@Scheduled` 처리기가 없어
 * 처리기가 돌려주는 등록 목록은 비어 나오므로 스케줄 작업은 빈 클래스의 어노테이션을 반사로 읽는다.
 * 클래스는 단순 이름으로 적는다 -- 패키지가 모듈에 따라 바뀌어도 같은 줄이 나오게 한다.
 */
class ContextInventoryIT(private val context: ApplicationContext) : AbstractIntegrationTest() {
    private val beanTypes: Map<String, Class<*>> = context.beanDefinitionNames
        .mapNotNull { name -> context.getType(name)?.let { name to ClassUtils.getUserClass(it) } }
        .toMap()

    @Test
    fun `기동한 컨텍스트의 인벤토리를 파일로 쓴다`() {
        val sections = linkedMapOf(
            "rest" to rest(),
            "stomp" to stomp(),
            "scheduled" to scheduled(),
            "pools" to pools(),
            "sqs-listeners" to sqsListeners(),
            "sqs-declared" to sqsDeclared(),
            "event-listeners" to eventListeners(),
            "conditional" to conditional(),
            "beans" to beanTypes.entries.map { (name, type) -> "$name ${typeName(type)}" }.sorted(),
        )
        val out = File(System.getProperty("user.dir"), "build/baseline/inventory.txt")
        out.parentFile.mkdirs()
        out.writeText(
            sections.entries.joinToString("\n") { (name, lines) ->
                "## $name (${lines.size})\n" +
                    lines.joinToString("\n")
            }.trimEnd() +
                "\n",
        )

        // 입력이 빠졌는데 빈 목록으로 조용히 통과하지 않게 한다 -- 비교가 빈 파일끼리 같다고 하는 것을 막는다.
        listOf("rest", "stomp", "scheduled", "event-listeners", "sqs-declared", "beans").forEach {
            assertThat(sections.getValue(it)).describedAs("인벤토리 $it").isNotEmpty()
        }
    }

    private fun rest(): List<String> =
        context.getBeansOfType(RequestMappingHandlerMapping::class.java).values.flatMap { mapping ->
            mapping.handlerMethods.map { (info, handler) ->
                val methods = info.methodsCondition.methods.map { it.name }.sorted().ifEmpty { listOf("*") }
                val paths = info.pathPatternsCondition?.patternValues.orEmpty().sorted()
                "${methods.joinToString(
                    ",",
                )} ${paths.joinToString(",")} -> ${handler.beanType.simpleName}#${handler.method.name}"
            }
        }.sorted()

    private fun stomp(): List<String> {
        val mapped = beanTypes.values.distinct().flatMap { type ->
            val prefix = AnnotatedElementUtils.findMergedAnnotation(
                type,
                MessageMapping::class.java,
            )?.value.orEmpty().joinToString(",")
            ReflectionUtils.getUniqueDeclaredMethods(type).flatMap { method ->
                listOfNotNull(
                    AnnotatedElementUtils.findMergedAnnotation(method, MessageMapping::class.java)
                        ?.let { "MESSAGE ${it.value.joinToString(",")}" },
                    AnnotatedElementUtils.findMergedAnnotation(method, SubscribeMapping::class.java)
                        ?.let { "SUBSCRIBE ${it.value.joinToString(",")}" },
                ).map { "$it (class=$prefix) -> ${type.simpleName}#${method.name}" }
            }
        }
        val endpoints = context.getBeansOfType(SimpleUrlHandlerMapping::class.java).values.flatMap { mapping ->
            mapping.urlMap.map { (url, handler) ->
                "ENDPOINT $url -> ${handler?.let { ClassUtils.getUserClass(it.javaClass).simpleName }}"
            }
        }
        return (mapped + endpoints).distinct().sorted()
    }

    private fun scheduled(): List<String> = beanTypes.flatMap { (bean, type) ->
        ReflectionUtils.getUniqueDeclaredMethods(type).flatMap { method ->
            AnnotatedElementUtils.getMergedRepeatableAnnotations(
                method,
                Scheduled::class.java,
                Schedules::class.java,
            ).map { s ->
                val trigger = listOf(
                    "cron" to s.cron,
                    "fixedDelay" to s.fixedDelayString,
                    "fixedRate" to s.fixedRateString,
                    "initialDelay" to s.initialDelayString,
                )
                    .filter { it.second.isNotEmpty() }
                    .joinToString(" ") { (key, raw) -> "$key=$raw[${context.environment.resolvePlaceholders(raw)}]" }
                "$bean ${type.simpleName}#${method.name} $trigger scheduler=${s.scheduler.ifEmpty {
                    "taskScheduler(기본)"
                }}"
            }
        }
    }.sorted()

    private fun pools(): List<String> =
        listOf(TaskScheduler::class.java, Executor::class.java, TaskExecutor::class.java)
            .flatMap { type -> context.getBeansOfType(type).entries }
            .distinctBy { it.key }
            .map { (name, pool) ->
                val prefix = (pool as? CustomizableThreadCreator)?.threadNamePrefix ?: "-"
                "$name ${ClassUtils.getUserClass(pool.javaClass).simpleName} prefix=$prefix"
            }.sorted()

    private fun sqsListeners(): List<String> = beanTypes.flatMap { (bean, type) ->
        ReflectionUtils.getUniqueDeclaredMethods(type).mapNotNull { method ->
            AnnotatedElementUtils.findMergedAnnotation(method, SqsListener::class.java)?.let {
                "$bean ${type.simpleName}#${method.name} queues=${it.value.joinToString(
                    ",",
                )} maxConcurrentMessages=${it.maxConcurrentMessages} maxMessagesPerPoll=${it.maxMessagesPerPoll}"
            }
        }
    }.sorted()

    /** 같은 이벤트 안의 번호가 실제 실행 순서다 -- `@Order` 값, 같으면 리스너 등록 순서(Spring 이 쓰는 그대로)로 센다. */
    private fun eventListeners(): List<String> {
        val adapters = (context as AbstractApplicationContext).applicationListeners
            .filterIsInstance<ApplicationListenerMethodAdapter>()
            .withIndex()
            .associate { (index, adapter) -> adapter.listenerId to (index to adapter.order) }
        val rows = beanTypes.values.distinct().flatMap { type ->
            ReflectionUtils.getUniqueDeclaredMethods(type).mapNotNull { method -> listenerRow(type, method, adapters) }
        }
        return rows.groupBy { it.event }.flatMap { (event, group) ->
            group.sortedWith(compareBy({ it.order }, { it.registration }, { it.text }))
                .mapIndexed { i, row -> "event=$event #${i + 1} ${row.text}" }
        }.sorted()
    }

    private fun listenerRow(type: Class<*>, method: Method, adapters: Map<String, Pair<Int, Int>>): Row? {
        val listener = AnnotatedElementUtils.findMergedAnnotation(method, EventListener::class.java) ?: return null
        val transactional = AnnotatedElementUtils.findMergedAnnotation(method, TransactionalEventListener::class.java)
        val async = AnnotatedElementUtils.findMergedAnnotation(method, Async::class.java)
            ?: AnnotatedElementUtils.findMergedAnnotation(type, Async::class.java)
        val event = (listener.classes.firstOrNull()?.java ?: method.parameterTypes.firstOrNull()).let {
            it?.simpleName
                ?: "?"
        }
        val timing = when {
            transactional != null ->
                "커밋 뒤(${transactional.phase})" +
                    if (transactional.fallbackExecution) "; 트랜잭션 없으면 즉시(fallbackExecution)" else "; 트랜잭션 없으면 안 돈다"

            else -> "동기"
        } + if (async != null) "; 비동기(풀=${async.value.ifEmpty { "기본" }})" else ""
        val id = "${method.declaringClass.name}.${method.name}(${method.parameterTypes.joinToString(",") { it.name }})"
        val (registration, order) = adapters[id] ?: (Int.MAX_VALUE to Int.MAX_VALUE)
        return Row(event, order, registration, "${type.simpleName}#${method.name} order=$order $timing")
    }

    private data class Row(val event: String, val order: Int, val registration: Int, val text: String)

    /**
     * 컴포넌트 스캔 후보 전부. **조건을 평가하지 않는다** -- 기본 스캐너는 자기 환경으로 `@Conditional` 을 따져
     * 꺼진 설정을 후보에서 빼므로, 이 프로파일에서 꺼진 것이 안 보인다. 테스트 지원 패키지는 뺀다.
     */
    private fun scannedClasses(): List<Class<*>> {
        val component = ComponentFilter(Component::class.java)
        val provider = object : ClassPathScanningCandidateComponentProvider(false) {
            override fun isCandidateComponent(metadataReader: MetadataReader) =
                component.match(metadataReader, metadataReaderFactory)
        }
        return provider.findCandidateComponents("com.heymoa")
            .mapNotNull { it.beanClassName }
            .filterNot { it.startsWith("com.heymoa.support.") }
            .map { Class.forName(it) }
    }

    /** 람다·JDK 프록시 이름의 번호는 어떤 테스트가 먼저 돌았는지에 따라 달라서 뗀다. */
    private fun typeName(type: Class<*>): String {
        val name = type.simpleName.ifEmpty { "(익명)" }
        if (name.startsWith(PROXY)) return PROXY
        return if (LAMBDA in name) name.substringBefore(LAMBDA) + LAMBDA else name
    }

    private fun nameOf(type: Class<*>) = type.name.removePrefix(type.packageName + ".")

    /** 큐 리스너 선언 전부와 지금 컨텍스트에 등록됐는지. 이 프로파일에서 꺼져 있어도 선언은 줄로 남는다. */
    private fun sqsDeclared(): List<String> = scannedClasses().flatMap { type ->
        ReflectionUtils.getUniqueDeclaredMethods(type).mapNotNull { method ->
            AnnotatedElementUtils.findMergedAnnotation(method, SqsListener::class.java)?.let {
                "${nameOf(
                    type,
                )}#${method.name} queues=${it.value.joinToString(
                    ",",
                )} registered=${context.getBeanNamesForType(type).isNotEmpty()}"
            }
        }
    }.sorted()

    /** 조건이 걸린 설정·빈과 실제로 등록됐는지. 꺼진 것도 줄이 남아야 모듈을 나눈 뒤 조건이 풀렸는지 보인다. */
    private fun conditional(): List<String> {
        val classes = scannedClasses()
        val onClass = classes.mapNotNull { type ->
            conditions(type)?.let {
                "class ${nameOf(type)} $it registered=${context.getBeanNamesForType(type).isNotEmpty()}"
            }
        }
        val onBeanMethod = classes.flatMap { type ->
            ReflectionUtils.getUniqueDeclaredMethods(type).mapNotNull { method ->
                val bean =
                    AnnotatedElementUtils.findMergedAnnotation(method, BeanAnnotation::class.java)
                        ?: return@mapNotNull null
                val name = bean.name.firstOrNull() ?: bean.value.firstOrNull() ?: method.name
                conditions(method)?.let {
                    "bean ${nameOf(type)}#${method.name} name=$name $it registered=${context.containsBean(name)}"
                }
            }
        }
        return (onClass + onBeanMethod).sorted()
    }

    private fun conditions(element: java.lang.reflect.AnnotatedElement): String? {
        val found = element.annotations
            .filter {
                it.annotationClass.java == Conditional::class.java ||
                    it.annotationClass.java.isAnnotationPresent(Conditional::class.java)
            }
            .map {
                it.toString().replace(
                    Regex("@[\\w.]+\\.(\\w+)\\("),
                    "@$1(",
                ).replace(Regex("[\\w.]+\\.(\\w+)\\.class"), "$1.class")
                    .replace(Regex("\\w+=(\\{\\}|\"\"),? ?"), "").replace(Regex(",\\s*\\)"), ")")
            }
        return found.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(" ", "conditions=[", "]")
    }

    private companion object {
        const val LAMBDA = "\$\$Lambda"
        const val PROXY = "\$Proxy"
    }
}
