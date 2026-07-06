package com.devspace.fairshareapi.currencies.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "currencies")
data class CurrencyProperties(
    val supported: List<Currency>,
)

data class Currency(
    val code: String,
    val name: String,
    val country: String,
)
