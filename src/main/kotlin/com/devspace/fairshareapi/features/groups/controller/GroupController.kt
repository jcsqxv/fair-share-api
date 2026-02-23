package com.devspace.fairshareapi.features.groups.controller

import com.devspace.fairshareapi.features.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.features.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.features.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.features.groups.service.GroupService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import java.util.*

@RestController
@RequestMapping("/api/v1/groups")
class GroupController(
    private val groupService: GroupService
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun createGroup(@Valid @RequestBody request: CreateGroupRequest): GroupDetailDTO {
        return groupService.createGroup(request)
    }

    @GetMapping
    fun getGroups(): List<GroupSummaryDTO> {
        return groupService.getGroups()
    }

    @GetMapping("/{group-id}")
    fun getGroup(@PathVariable("group-id") groupId: String): GroupDetailDTO {
        return groupService.getGroup(UUID.fromString(groupId))
    }
}
