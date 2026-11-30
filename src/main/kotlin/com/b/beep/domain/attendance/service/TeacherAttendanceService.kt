package com.b.beep.domain.attendance.service

import com.b.beep.domain.attendance.controller.dto.request.UpdateStatusRequest
import com.b.beep.domain.attendance.controller.dto.request.UpdateStatusesRequest
import com.b.beep.domain.attendance.controller.dto.response.AttendanceRoomResponse
import com.b.beep.domain.attendance.controller.dto.response.AttendanceStudentResponse
import com.b.beep.domain.attendance.controller.dto.response.AttendanceTypeResponse
import com.b.beep.domain.attendance.controller.dto.response.RoomAttendanceResponse
import com.b.beep.domain.attendance.controller.dto.response.RoomAttendanceStudentResponse
import com.b.beep.domain.attendance.controller.dto.response.RoomAttendanceSummaryResponse
import com.b.beep.domain.attendance.controller.dto.response.StatusResponse
import com.b.beep.domain.attendance.domain.CheckpointResolver
import com.b.beep.domain.attendance.domain.RoomCheckpointResolver
import com.b.beep.domain.attendance.domain.entity.AttendanceEntity
import com.b.beep.domain.attendance.domain.entity.AttendanceTypeEntity
import com.b.beep.domain.attendance.error.AttendanceError
import com.b.beep.domain.attendance.repository.AttendanceQueryRepository
import com.b.beep.domain.attendance.repository.AttendanceRepository
import com.b.beep.domain.attendance.repository.AttendanceSortModeDefaultRepository
import com.b.beep.domain.attendance.repository.AttendanceSortModeRepository
import com.b.beep.domain.checkpoint.controller.dto.response.CheckpointSimpleResponse
import com.b.beep.domain.checkpoint.domain.entity.AttendanceCheckpointEntity
import com.b.beep.domain.checkpoint.error.CheckpointError
import com.b.beep.domain.checkpoint.repository.AttendanceCheckpointRepository
import com.b.beep.domain.room.domain.entity.RoomEntity
import com.b.beep.domain.room.error.RoomError
import com.b.beep.domain.room.repository.RoomRepository
import com.b.beep.domain.user.domain.entity.StudentInfoEntity
import com.b.beep.domain.user.domain.entity.UserEntity
import com.b.beep.domain.user.error.UserError
import com.b.beep.domain.user.repository.StudentInfoRepository
import com.b.beep.domain.user.repository.UserRepository
import com.b.beep.global.exception.CustomException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneId

@Service
@Transactional
class TeacherAttendanceService(
    private val studentInfoRepository: StudentInfoRepository,
    private val attendanceRepository: AttendanceRepository,
    private val checkpointResolver: CheckpointResolver,
    private val checkpointRepository: AttendanceCheckpointRepository,
    private val attendanceQueryRepository: AttendanceQueryRepository,
    private val roomRepository: RoomRepository,
    private val attendanceTypeService: AttendanceTypeService,
    private val userRepository: UserRepository,
    private val attendancePlacementService: AttendancePlacementService,
    private val roomCheckpointResolver: RoomCheckpointResolver,
    private val attendanceSortModeRepository: AttendanceSortModeRepository,
    private val attendanceSortModeDefaultRepository: AttendanceSortModeDefaultRepository
) {
    fun updateStudentStatuses(request: UpdateStatusesRequest) {
        val targetDate = request.date ?: LocalDate.now(ZoneId.of("Asia/Seoul"))
        val userIds = request.userIds.distinct()
        val roomId = request.roomId
        if (roomId != null) {
            val users = userRepository.findAllByIdInAndIsDeletedFalse(userIds)
            if (users.size != userIds.size) throw CustomException(UserError.USER_NOT_FOUND)
            updateRoomStatuses(users, request.typeId, targetDate, request.checkpointId, roomId)
            return
        }

        userIds.forEach { userId ->
            updateStudentStatus(
                UpdateStatusRequest(
                    userId = userId,
                    statusId = request.typeId,
                    date = targetDate,
                    checkpointId = request.checkpointId
                )
            )
        }
    }

    fun updateStudentStatus(request: UpdateStatusRequest) {
        val user = userRepository.findByIdAndIsDeletedFalse(request.userId)
            ?: throw CustomException(UserError.USER_NOT_FOUND)

        val targetDate = request.date ?: LocalDate.now(ZoneId.of("Asia/Seoul"))
        val roomId = request.roomId
        if (roomId != null) {
            updateRoomStatuses(listOf(user), request.statusId, targetDate, request.checkpointId, roomId)
            return
        }

        val status = attendanceTypeService.getAttendanceTypeEntityById(request.statusId)
        val targetCheckpoint = request.checkpointId?.let { checkpointRepository.findByIdOrNull(it) }
            ?: run {
                val grade = studentInfoRepository.findByUser(user)?.grade
                roomCheckpointResolver.getCurrentCheckpointOrNearest(
                    date = targetDate,
                    room = null,
                    requestedGrade = grade
                )
            }
        val attendance = attendanceRepository.findByCheckpointAndUserAndDate(targetCheckpoint, user, targetDate)
        saveStudentStatus(user, status, targetDate, targetCheckpoint, attendance)
    }

    private fun updateRoomStatuses(
        users: List<UserEntity>,
        typeId: Long,
        date: LocalDate,
        checkpointId: Long?,
        roomId: Long
    ) {
        val room = getActiveRoom(roomId)
        val checkpoint = if (checkpointId != null) {
            checkpointRepository.findByIdAndIsDeletedFalse(checkpointId)
                ?: throw CustomException(CheckpointError.CHECKPOINT_NOT_FOUND)
        } else {
            roomCheckpointResolver.getCurrentCheckpointOrNearest(date, room, requestedGrade = null)
        }
        val placements = attendancePlacementService.resolvePlacements(users, date, checkpoint)
        if (users.any { placements[it.id]?.room?.id != roomId }) {
            throw CustomException(AttendanceError.ROOM_PLACEMENT_CHANGED)
        }

        val status = attendanceTypeService.getAttendanceTypeEntityById(typeId)
        users.forEach { user ->
            saveStudentStatus(user, status, date, checkpoint, placements[user.id]?.attendance)
        }
    }

    private fun saveStudentStatus(
        user: UserEntity,
        status: AttendanceTypeEntity,
        date: LocalDate,
        checkpoint: AttendanceCheckpointEntity,
        attendance: AttendanceEntity?
    ) {
        if (status.name == AttendanceTypeEntity.NOT_ATTENDED_TYPE_NAME) {
            attendance?.let {
                if (!it.isSystemDerived()) {
                    attendanceRepository.delete(it)
                }
            }
            return
        }

        val record = attendance?.apply { type = status } ?: AttendanceEntity(
            user = user,
            checkpoint = checkpoint,
            type = status,
            date = date
        )
        attendanceRepository.save(record)
    }

    fun getAttendances(
        date: LocalDate?,
        checkpointId: Long?,
        roomId: Long?,
        statusId: Long?,
        grade: Int?,
        classNumber: Int?,
        isCurrentCheckpoint: Boolean = true
    ): List<AttendanceStudentResponse> {
        val targetDate = date ?: LocalDate.now(ZoneId.of("Asia/Seoul"))
        val room = roomId?.let {
            roomRepository.findByIdAndIsDeletedFalse(it) ?: throw CustomException(RoomError.ROOM_NOT_FOUND)
        }

        val checkpoint = if (isCurrentCheckpoint) {
            roomCheckpointResolver.getCurrentCheckpointOrNearest(
                date = targetDate,
                room = room,
                requestedGrade = grade
            )
        } else {
            checkpointId?.let {
                checkpointRepository.findByIdAndIsDeletedFalse(it)
                    ?: throw CustomException(CheckpointError.CHECKPOINT_NOT_FOUND)
            }
        }

        val status = statusId?.let { attendanceTypeService.getAttendanceTypeEntityById(it) }
        val useRoomPlacementFilter = room != null && checkpoint != null
        val users = attendanceQueryRepository.findAllByFilters(
            date = targetDate,
            checkpoint = checkpoint,
            room = if (useRoomPlacementFilter) null else room,
            status = status,
            grade = grade,
            classNumber = classNumber,
            isCurrentCheckpoint = isCurrentCheckpoint
        )
        if (isCurrentCheckpoint && grade != null && classNumber != null && checkpoint != null) {
            val placements = attendancePlacementService.resolvePlacements(users, targetDate, checkpoint)
            return users.filter { room == null || placements[it.id]?.room?.id == room.id }
                .map { it.toResponse(targetDate, checkpoint, placements[it.id]) }
        }

        val filteredUsers = if (useRoomPlacementFilter) {
            val placementRoomByUserId = attendancePlacementService.resolveRooms(users, targetDate, checkpoint!!)
            users.filter { placementRoomByUserId[it.id]?.id == room!!.id }
        } else {
            users
        }

        return filteredUsers.map { it.toResponse(targetDate, checkpoint) }
    }

    @Transactional(readOnly = true)
    fun getRoomAttendance(roomId: Long): RoomAttendanceResponse {
        val date = LocalDate.now(ZoneId.of("Asia/Seoul"))
        val room = getActiveRoom(roomId)
        val checkpoint = roomCheckpointResolver.getCurrentCheckpointOrNearest(date, room, requestedGrade = null)
        val sortModes = attendanceSortModeRepository.findAllByDateAndCheckpoint(date, checkpoint)
        val users = attendanceQueryRepository.findAllByFilters(date = date, checkpoint = checkpoint)
        val placements = attendancePlacementService.resolvePlacements(users, date, checkpoint, sortModes)
        val grade = room.grade
        val classNumber = room.classNumber
        val classRoster = if (grade != null && classNumber != null) {
            val type = sortModes.firstOrNull { it.grade == grade }?.type
                ?: attendanceSortModeDefaultRepository
                    .findAllByDayOfWeekAndCheckpointInAndTypeIsDeletedFalse(date.dayOfWeek, listOf(checkpoint))
                    .firstOrNull { it.grade == grade }?.type
            when (type?.name) {
                AttendanceTypeEntity.CLASSROOM_STUDY_TYPE_NAME, AttendanceTypeEntity.AFTER_SCHOOL_TYPE_NAME ->
                    placements.filterValues { it.studentInfo?.grade == grade && it.studentInfo.classNumber == classNumber }
                else -> null
            }
        } else {
            null
        }

        val students = users.mapNotNull { user ->
            val placement = placements[user.id] ?: return@mapNotNull null
            val canEdit = placement.room?.id == roomId
            if (!canEdit && classRoster?.containsKey(user.id) != true) return@mapNotNull null
            val studentInfo = placement.studentInfo ?: throw CustomException(UserError.STUDENT_INFO_NOT_FOUND)

            RoomAttendanceStudentResponse(
                userId = user.id!!,
                name = user.name,
                studentId = generateStudentId(studentInfo),
                status = placement.attendance?.type?.let(AttendanceTypeResponse::of),
                isLate = placement.attendance?.isLate ?: false,
                placementType = placement.placementType?.let(AttendanceTypeResponse::of),
                placementRoomId = placement.room?.id,
                placementRoomName = placement.room?.name,
                canEdit = canEdit
            )
        }

        return RoomAttendanceResponse(
            date = date,
            checkpoint = CheckpointSimpleResponse.of(checkpoint),
            summary = classRoster?.let { summarizeClassAttendance(it.values, roomId) },
            students = students
        )
    }

    private fun summarizeClassAttendance(
        classRoster: Collection<AttendancePlacement>,
        roomId: Long
    ): RoomAttendanceSummaryResponse {
        val countsByStatus = classRoster.mapNotNull { it.attendance?.type?.name }.groupingBy { it }.eachCount()

        return RoomAttendanceSummaryResponse(
            presentCount = classRoster.count { placement ->
                val attendance = placement.attendance
                placement.room?.id == roomId && attendance != null &&
                    !attendance.isSystemDerived() && attendance.type.name !in NON_PRESENT_TYPES
            },
            totalCount = classRoster.size,
            outSleepingCount = countsByStatus[AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME] ?: 0,
            outgoingCount = countsByStatus[AttendanceTypeEntity.OUTGOING_TYPE_NAME] ?: 0,
            roomMoveCount = countsByStatus[AttendanceTypeEntity.SHIFT_ATTEND_TYPE_NAME] ?: 0
        )
    }

    fun getAllCheckpointAttendances(
        date: LocalDate?,
        roomId: Long?,
        statusId: Long?,
        grade: Int?,
        classNumber: Int?
    ): List<AttendanceStudentResponse> {
        val targetDate = date ?: LocalDate.now(ZoneId.of("Asia/Seoul"))

        val room = roomId?.let {
            roomRepository.findByIdAndIsDeletedFalse(it) ?: throw CustomException(RoomError.ROOM_NOT_FOUND)
        }
        val status = statusId?.let { attendanceTypeService.getAttendanceTypeEntityById(it) }

        val users = attendanceQueryRepository.findAllByFilters(
            date = targetDate,
            checkpoint = null,
            room = room,
            status = status,
            grade = grade,
            classNumber = classNumber,
            isCurrentCheckpoint = false
        )

        return users.map { it.toResponse(targetDate, checkpoint = null) }
    }

    private fun UserEntity.toResponse(
        date: LocalDate,
        checkpoint: AttendanceCheckpointEntity?,
        placement: AttendancePlacement? = null
    ): AttendanceStudentResponse {
        val studentInfo = placement?.studentInfo ?: studentInfoRepository.findByUser(this)
            ?: throw CustomException(UserError.STUDENT_INFO_NOT_FOUND)
        val attendances = if (placement != null) listOfNotNull(placement.attendance)
            else attendanceRepository.findAllByUserAndDate(this, date)
        val checkpoints = checkpoint?.let { listOf(it) }
            ?: run {
                val grade = studentInfo.grade
                checkpointResolver.getCheckpointsForStudent(grade, date.dayOfWeek)
            }

        val attendanceMap = attendances.associateBy { it.checkpoint.id }
        val statuses = checkpoints.map { checkpoint ->
            val attendance = attendanceMap[checkpoint.id]
            StatusResponse(CheckpointSimpleResponse.of(checkpoint),
                attendance?.type?.let { AttendanceTypeResponse.of(it) },
                isLate = attendance?.isLate ?: false)
        }

        val room = placement?.room?.takeUnless { it.isDeleted }
        return AttendanceStudentResponse(
            userId = this.id!!,
            username = this.username,
            name = this.name,
            studentId = generateStudentId(studentInfo),
            statuses = statuses,
            room = room?.let { AttendanceRoomResponse(it.id!!, it.name) },
            typeName = room?.let { placement.placementType?.name }
        )
    }

    private fun generateStudentId(studentInfo: StudentInfoEntity): String {
        return String.format("%d%d%02d", studentInfo.grade, studentInfo.classNumber, studentInfo.num)
    }

    private fun getActiveRoom(roomId: Long): RoomEntity =
        roomRepository.findByIdAndIsDeletedFalse(roomId) ?: throw CustomException(RoomError.ROOM_NOT_FOUND)

    companion object {
        private val NON_PRESENT_TYPES = setOf(
            AttendanceTypeEntity.NOT_ATTENDED_TYPE_NAME,
            AttendanceTypeEntity.DEFAULT_ABSENCE_TYPE_NAME,
            AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME,
            AttendanceTypeEntity.OUTGOING_TYPE_NAME,
            AttendanceTypeEntity.SCHOOL_EVENT_TYPE_NAME
        )
    }
}
