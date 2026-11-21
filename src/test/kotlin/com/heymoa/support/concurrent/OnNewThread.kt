package com.heymoa.support.concurrent

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor

private val threadPerTask = Executor { Thread.ofPlatform().daemon().start(it) }

/** 공용 풀(`ForkJoinPool.commonPool`)은 CPU 수 - 1 개라 잠금에 막힐 작업을 그보다 많이 띄우면 뒤의 것이 시작하지 못합니다. 작업마다 새 스레드에서 돌립니다. */
fun <T> onNewThread(block: () -> T): CompletableFuture<T> = CompletableFuture.supplyAsync(block, threadPerTask)
