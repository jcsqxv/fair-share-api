package com.devspace.fairshareapi.shared.logging

import org.slf4j.MDC
import java.security.SecureRandom

/**
 * A short reference, such as `7KQ2-MX9D`, that every log line of one request, or of one run of a job,
 * carries. It is kept in the MDC, so the JSON logs hold it as the field `reference`. The API always makes
 * it itself: one that a client sends is ignored, so nobody can write into the logs.
 */
object RequestReference {
    const val HEADER = "X-Request-Reference"
    const val MDC_KEY = "reference"

    // Without 0, O, 1, I and L, which are easily mixed up when read out or typed over
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val HALF = 4
    private val random = SecureRandom()

    fun create(): String = "${part()}-${part()}"

    /** The reference of the work this thread is doing, or null outside a request or a job. */
    fun current(): String? = MDC.get(MDC_KEY)

    /** Runs [block] with [reference] on its log lines, then puts back what was there, also after an error. */
    fun <T> within(
        reference: String = create(),
        block: () -> T,
    ): T {
        val previous = current()
        MDC.put(MDC_KEY, reference)
        try {
            return block()
        } finally {
            if (previous == null) MDC.remove(MDC_KEY) else MDC.put(MDC_KEY, previous)
        }
    }

    /** [task] for another thread, with this thread's reference; without one, each run gets its own. */
    fun carry(task: Runnable): Runnable {
        val reference = current()
        return Runnable { within(reference ?: create()) { task.run() } }
    }

    private fun part(): String = String(CharArray(HALF) { ALPHABET[random.nextInt(ALPHABET.length)] })
}
