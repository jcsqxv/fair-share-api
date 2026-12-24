package com.devspace.fairshareapi.notifications.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Each kind of notification decides its own channels, so no caller can pick the wrong ones (FS-048). */
class NotificationTypeTest {
    @Test
    fun `a removal is emailed only, as the person can no longer open the group`() {
        assertThat(NotificationType.MEMBER_REMOVED.inApp).isFalse()
        assertThat(NotificationType.MEMBER_REMOVED.email).isTrue()
    }

    @Test
    fun `a join is shown in the app only, as it is too common to email about`() {
        assertThat(NotificationType.MEMBER_JOINED.inApp).isTrue()
        assertThat(NotificationType.MEMBER_JOINED.email).isFalse()
    }

    @Test
    fun `the answer to a join request is emailed only, as the person may not be a member`() {
        listOf(NotificationType.JOIN_APPROVED, NotificationType.JOIN_REJECTED).forEach {
            assertThat(it.inApp).describedAs(it.name).isFalse()
            assertThat(it.email).describedAs(it.name).isTrue()
        }
    }

    @Test
    fun `everything else goes both ways`() {
        val both =
            NotificationType.entries -
                setOf(
                    NotificationType.MEMBER_REMOVED,
                    NotificationType.MEMBER_JOINED,
                    NotificationType.JOIN_APPROVED,
                    NotificationType.JOIN_REJECTED,
                )

        both.forEach {
            assertThat(it.inApp).describedAs(it.name).isTrue()
            assertThat(it.email).describedAs(it.name).isTrue()
        }
    }
}
