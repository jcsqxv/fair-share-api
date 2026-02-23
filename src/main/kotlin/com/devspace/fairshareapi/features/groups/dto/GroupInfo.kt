package com.devspace.fairshareapi.features.groups.dto

import com.devspace.fairshareapi.features.groups.domain.Group

interface GroupInfo {
    fun getGroupEntity(): Group
    fun getMemberCount(): Long
}
