package org.hql.polygon.fixtures

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.function.Function

internal class FutureFixture {
    class Price {
        val a = CompletableFuture<Int>()
        val b = CompletableFuture<Int>()
        val c = CompletableFuture<Int>()
        val p = a.applyToEither(b) { it }
        val r = p.thenCombine(c) { price, rate -> price * rate }
    }

    val pending = Price()
    val priceReady = Price().apply { a.complete(2) }
    val rateReady = Price().apply { c.complete(3) }
    val finished = Price().apply {
        a.complete(2)
        c.complete(3)
    }
    val resultOnly = retainOnlyResult()

    private fun retainOnlyResult() = Price().r

    private val queue = mutableListOf<Runnable>()
    private val executor = Executor { queue.add(it) }
    private val identity = Function.identity<Int>()
    val done = CompletableFuture.completedFuture(1)
    val waiting = CompletableFuture<Int>()
    val queued = done.thenApplyAsync(identity, executor)
    val queuedEither = done.applyToEitherAsync(waiting, identity, executor)
    val afterQueue = queued.thenApply(identity)
    val firstReady = done.thenCombine(waiting) { x, y -> x + y }
    val repeated = waiting.thenCombine(waiting) { x, y -> x + y }

    val successfulNull = CompletableFuture<Int?>().apply { complete(null) }
    val cyclic = CompletableFuture.completedFuture(arrayOfNulls<Any>(1).apply { this[0] = this })
    val failed = CompletableFuture.failedFuture<Int>(IllegalStateException())
    val afterFailure = failed.thenCombine(waiting) { x, y -> x + y }
    val cancelled = CompletableFuture<Int>()
    val afterCancellation = cancelled.thenApply(identity)
    val cancelledTarget = waiting.thenApply(identity).apply { cancel(false) }
    val subclass = object : CompletableFuture<Int>() {}

    init {
        cancelled.cancel(false)
    }
}
