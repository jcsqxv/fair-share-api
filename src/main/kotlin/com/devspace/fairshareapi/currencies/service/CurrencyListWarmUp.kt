package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.shared.logging.RequestReference
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/**
 * Loads the supported-currency list once the app is up, in the background, so the first group
 * created or currency changed doesn't wait for the provider. A failure is only logged: the first
 * request that needs the list fetches it as usual.
 */
@Component
class CurrencyListWarmUp(
    private val exchangeRateCacheService: ExchangeRateCacheService,
    @param:Value($$"${app.exchange-rates.warm-up:true}")
    private val enabled: Boolean,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @EventListener(ApplicationReadyEvent::class)
    fun onReady() {
        if (enabled) Thread.ofVirtual().name("currency-list-warm-up").start(RequestReference.carry { warmUp() })
    }

    fun warmUp() {
        try {
            exchangeRateCacheService.fetchSupportedCurrencies()
        } catch (ex: Exception) {
            logger.warn("Could not load the currency list at startup; the first request will try again: {}", ex.message)
        }
    }
}
