package com.devspace.fairshareapi.shared

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate

/** Counts the SQL statements [block] runs, through Hibernate and through JdbcTemplate, which Hibernate's count misses. */
fun EntityManagerFactory.countQueries(block: () -> Unit): Long {
    val statistics = unwrap(SessionFactory::class.java).statistics
    val logger = LoggerFactory.getLogger(JdbcTemplate::class.java) as Logger
    val level = logger.level
    val additive = logger.isAdditive
    val appender = ListAppender<ILoggingEvent>().apply { start() }
    statistics.isStatisticsEnabled = true
    statistics.clear()
    logger.level = Level.DEBUG
    logger.isAdditive = false
    logger.addAppender(appender)
    try {
        block()
        return statistics.prepareStatementCount + appender.list.count { it.formattedMessage.startsWith("Executing prepared SQL statement") }
    } finally {
        logger.detachAppender(appender)
        logger.isAdditive = additive
        logger.level = level
        statistics.isStatisticsEnabled = false
    }
}
