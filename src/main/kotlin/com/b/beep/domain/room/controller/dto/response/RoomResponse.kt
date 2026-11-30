package com.b.beep.domain.room.controller.dto.response

import com.b.beep.domain.room.domain.entity.RoomEntity
import com.fasterxml.jackson.annotation.JsonInclude

data class RoomResponse(
    val id: Long,
    val name: String,
    val grade: Int?,
    val classNumber: Int?,
    val floor: Int?,
    val clubName: String?,
    val currentStudentCount: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val totalStudentCount: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val outSleepingCount: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val outgoingCount: Int? = null
) {
    companion object {
        fun of(entity: RoomEntity, name: String = entity.name, currentStudentCount: Int? = null): RoomResponse {
            return RoomResponse(
                id = entity.id!!,
                name = name,
                grade = entity.grade,
                classNumber = entity.classNumber,
                floor = entity.floor,
                clubName = entity.clubName,
                currentStudentCount = currentStudentCount
            )
        }
    }
}
