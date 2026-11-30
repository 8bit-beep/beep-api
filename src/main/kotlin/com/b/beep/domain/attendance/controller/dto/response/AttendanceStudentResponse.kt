package com.b.beep.domain.attendance.controller.dto.response

import com.fasterxml.jackson.annotation.JsonInclude

data class AttendanceStudentResponse(
    val userId: Long,
    val name: String,
    val username: String,
    val studentId: String,
    val statuses: List<StatusResponse>,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val room: AttendanceRoomResponse? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val typeName: String? = null
)

data class AttendanceRoomResponse(val id: Long, val name: String)
