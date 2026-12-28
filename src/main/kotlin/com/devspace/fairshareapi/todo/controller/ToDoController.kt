package com.devspace.fairshareapi.todo.controller

import com.devspace.fairshareapi.todo.dto.ToDoDTO
import com.devspace.fairshareapi.todo.service.ToDoService
import io.swagger.v3.oas.annotations.Operation
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/account/to-do")
class ToDoController(
    private val toDoService: ToDoService,
) {
    @Operation(
        description =
            "What is waiting for the caller across their active groups, newest first: payments to check, disputed payments " +
                "to send again, and requests to join. At most the newest 100. Something answered is gone on the next request.",
    )
    @GetMapping
    fun getToDo(): List<ToDoDTO> = toDoService.getMine()
}
