package com.devspace.fairshareapi.shared.deployment

import java.io.File

/** The settings in the [env] part of a Fly file, which the hosted app starts with. */
object FlyFile {
    private val line = Regex("""^\s*(\w+) = (?:"(.*)"|'(.*)')$""")

    fun settings(app: String): Map<String, String> =
        File("hosting/$app.fly.toml")
            .readLines()
            .dropWhile { it != "[env]" }
            .mapNotNull(line::matchEntire)
            .associate { it.groupValues[1] to it.groupValues[2] + it.groupValues[3] }
}
