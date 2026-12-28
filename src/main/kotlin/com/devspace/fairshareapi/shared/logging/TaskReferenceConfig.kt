package com.devspace.fairshareapi.shared.logging

import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator

/** Puts a [RequestReference] on the log lines of work that runs outside a request's own thread. */
@Configuration
class TaskReferenceConfig {
    /** Work a request hands to Spring's task executor keeps the request's reference. */
    @Bean
    fun carryReference(): TaskDecorator = TaskDecorator(RequestReference::carry)

    /**
     * Each run of a scheduled job gets a reference of its own. It replaces [carryReference] on the scheduler:
     * a job plans its next run while still running, so carrying would give every run the first one's reference.
     */
    @Bean
    fun referencePerJobRun(): ThreadPoolTaskSchedulerCustomizer =
        ThreadPoolTaskSchedulerCustomizer { scheduler ->
            scheduler.setTaskDecorator { run -> Runnable { RequestReference.within { run.run() } } }
        }
}
