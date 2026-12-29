package com.devspace.fairshareapi.users.service

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Stands in for the address in Keycloak that deletes a sign-in. Without other [answers], it says the sign-in is gone. */
class FakeKeycloak {
    val url: String get() = "http://localhost:${server.address.port}/fairshare-sign-in"

    /** The method and the Authorization header of each request. */
    val requests = CopyOnWriteArrayList<String>()

    /** What it does with each request in turn; the last goes for all that follow. */
    @Volatile
    var answers: List<(HttpExchange) -> Int> = listOf(GONE)

    private val server: HttpServer =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/fairshare-sign-in") { exchange ->
                val answer =
                    synchronized(requests) {
                        requests += "${exchange.requestMethod} ${exchange.requestHeaders.getFirst("Authorization")}"
                        answers.getOrElse(requests.size - 1) { answers.last() }
                    }
                exchange.use { it.sendResponseHeaders(answer(it), -1) }
            }
            start()
        }

    fun reset() {
        requests.clear()
        answers = listOf(GONE)
    }

    fun stop() = server.stop(0)

    companion object {
        val GONE = answering(204)

        /** Longer than the tests' time limit of a second. */
        val TOO_SLOW: (HttpExchange) -> Int = {
            Thread.sleep(1_500)
            204
        }

        fun answering(status: Int): (HttpExchange) -> Int = { status }
    }
}
