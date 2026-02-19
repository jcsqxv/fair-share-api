package com.devspace.fairshareapi

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.data.jpa.repository.config.EnableJpaAuditing

@SpringBootApplication
@EnableJpaAuditing
class FairShareApiApplication

fun main(args: Array<String>) {
    runApplication<FairShareApiApplication>(*args)
}
