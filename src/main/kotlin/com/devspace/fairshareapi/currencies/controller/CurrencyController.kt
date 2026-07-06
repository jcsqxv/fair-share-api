package com.devspace.fairshareapi.currencies.controller


import com.devspace.fairshareapi.currencies.config.Currency
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class CurrencyController(
    private val exchangeRateService: ExchangeRateService
) {

    @GetMapping("/currencies/supported")
    fun getSupportedCurrencies(): List<Currency> {
        return exchangeRateService.getSupportedCurrencies()
    }
}
