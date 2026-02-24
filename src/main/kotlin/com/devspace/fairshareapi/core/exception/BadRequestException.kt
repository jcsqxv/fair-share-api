package com.devspace.fairshareapi.core.exception

open class BadRequestException(val code: String, message: String) : RuntimeException(message)

class BusinessRuleException(message: String) : BadRequestException("BUSINESS_RULE_VIOLATION", message)

class ArchivedGroupException(message: String) : BadRequestException("GROUP_ARCHIVED", message)
