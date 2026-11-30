package com.b.beep.domain.attendance.controller.dto.response

import com.b.beep.domain.checkpoint.controller.dto.response.CheckpointSimpleResponse
import java.time.LocalDate

data class RoomAttendanceResponse(
    val date: LocalDate,
    val checkpoint: CheckpointSimpleResponse,
    val summary: RoomAttendanceSummaryResponse?,
    val students: List<RoomAttendanceStudentResponse>
)

data class RoomAttendanceSummaryResponse(
    val presentCount: Int,
    val totalCount: Int,
    val outSleepingCount: Int,
    val outgoingCount: Int,
    val roomMoveCount: Int
)

data class RoomAttendanceStudentResponse(
    val userId: Long,
    val name: String,
    val studentId: String,
    val status: AttendanceTypeResponse?,
    val isLate: Boolean,
    val placementType: AttendanceTypeResponse?,
    val placementRoomId: Long?,
    val placementRoomName: String?,
    val canEdit: Boolean
)
