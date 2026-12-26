package com.devspace.fairshareapi.shared.web

import com.devspace.fairshareapi.shared.exception.BadRequestException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * Refuses a `sort` value holding a '%' before any list reads it. Spring Data URL-decodes sort values a
 * second time, so a '%' either breaks that step or lets an encoded value through as another, and no
 * real sort field contains one.
 */
class SortParameterGuard : HandlerInterceptor {
    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        if (request.getParameterValues(SORT).orEmpty().any { '%' in it }) {
            throw BadRequestException("INVALID_SORT", "Sort values can't contain '%'.")
        }
        return true
    }

    private companion object {
        const val SORT = "sort"
    }
}

@Configuration
class WebConfig : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(SortParameterGuard())
    }
}
