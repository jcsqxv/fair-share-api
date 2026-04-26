package com.devspace.fairshareapi

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class FairShareApplication

fun main(args: Array<String>) {
    runApplication<FairShareApplication>(*args)
}
