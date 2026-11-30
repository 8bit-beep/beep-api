package com.b.beep.domain.room.service

import com.b.beep.domain.attendance.domain.RoomCheckpointResolver
import com.b.beep.domain.attendance.domain.entity.AttendanceTypeEntity
import com.b.beep.domain.attendance.repository.AttendanceRepository
import com.b.beep.domain.checkpoint.domain.entity.AttendanceCheckpointEntity
import com.b.beep.domain.room.controller.dto.request.CreateRoomRequest
import com.b.beep.domain.room.controller.dto.request.UpdateRoomRequest
import com.b.beep.domain.room.controller.dto.response.RoomBeaconResponse
import com.b.beep.domain.room.controller.dto.response.RoomResponse
import com.b.beep.domain.room.domain.RoomClubNameResolver
import com.b.beep.domain.room.domain.entity.RoomEntity
import com.b.beep.domain.room.error.RoomError
import com.b.beep.domain.room.repository.RoomRepository
import com.b.beep.domain.user.domain.entity.UserEntity
import com.b.beep.domain.user.repository.StudentInfoRepository
import com.b.beep.domain.user.repository.StudentScheduleRepository
import com.b.beep.global.exception.CustomException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneId

@Service
@Transactional
class RoomService(
    private val roomRepository: RoomRepository,
    private val roomCheckpointResolver: RoomCheckpointResolver,
    private val studentScheduleRepository: StudentScheduleRepository,
    private val attendanceRepository: AttendanceRepository,
    private val roomClubNameResolver: RoomClubNameResolver,
    private val beaconService: BeaconService,
    private val studentInfoRepository: StudentInfoRepository
) {
    fun createRoom(request: CreateRoomRequest): RoomResponse {
        if (roomRepository.existsByNameAndIsDeletedFalse(request.name)) {
            throw CustomException(RoomError.ROOM_ALREADY_EXISTS)
        }
        val room = roomRepository.save(
            RoomEntity(
                name = request.name,
                grade = request.grade,
                classNumber = request.classNumber,
                floor = request.floor,
                clubName = request.clubName
            )
        )
        return RoomResponse.of(room)
    }

    @Transactional(readOnly = true)
    fun getRooms(): List<RoomResponse> {
        val rooms = roomRepository.findAllByIsDeletedFalse()
            .sortedWith(compareBy(
                { it.floor ?: Int.MAX_VALUE },
                { getRoomSortPriority(it) },
                { it.grade ?: Int.MAX_VALUE },
                { it.classNumber ?: Int.MAX_VALUE },
                { it.name }
            ))

        return toRoomResponses(rooms)
    }

    @Transactional(readOnly = true)
    fun getBeaconRooms(): List<RoomBeaconResponse> {
        return roomRepository.findAllByGradeIsNotNullAndClassNumberIsNotNullAndIsDeletedFalse()
            .mapNotNull { room ->
                val beacon = beaconService.getBeacon(room) ?: return@mapNotNull null
                RoomBeaconResponse(
                    id = room.id!!,
                    name = room.name,
                    grade = room.grade!!,
                    classNumber = room.classNumber!!,
                    beacon = beacon
                )
            }
            .sortedWith(compareBy({ it.grade }, { it.classNumber }, { it.id }))
    }

    private fun getRoomSortPriority(room: RoomEntity): Int {
        return when {
            room.grade != null && room.classNumber != null -> 0
            room.name.startsWith("프로젝트") -> 1
            room.name.contains("랩") -> 2
            else -> 3
        }
    }

    @Transactional(readOnly = true)
    fun getRoom(roomId: Long): RoomResponse = toRoomResponses(listOf(getRoomEntityById(roomId))).single()

    fun updateRoom(roomId: Long, request: UpdateRoomRequest): RoomResponse {
        val room = getRoomEntityById(roomId)
        if (room.name != request.name && roomRepository.existsByNameAndIsDeletedFalse(request.name)) {
            throw CustomException(RoomError.ROOM_ALREADY_EXISTS)
        }
        room.name = request.name
        room.grade = request.grade
        room.classNumber = request.classNumber
        room.floor = request.floor
        room.clubName = request.clubName
        return RoomResponse.of(room)
    }

    fun deleteRoom(roomId: Long) {
        val room = getRoomEntityById(roomId)
        room.name = "${room.name}_deleted_${room.id}"
        room.isDeleted = true
    }

    fun getRoomEntityById(roomId: Long): RoomEntity {
        return roomRepository.findByIdAndIsDeletedFalse(roomId)
            ?: throw CustomException(RoomError.ROOM_NOT_FOUND)
    }

    private fun getToday(): LocalDate {
        return LocalDate.now(ZoneId.of("Asia/Seoul"))
    }

    private fun toRoomResponses(rooms: List<RoomEntity>): List<RoomResponse> {
        val today = getToday()
        val checkpointByRoomId = roomCheckpointResolver.getCurrentCheckpoints(today, rooms)
        val displayNameByRoomId = roomClubNameResolver.resolveDisplayNames(rooms, today)
        val studentsByClass = if (rooms.any { it.grade != null && it.classNumber != null }) {
            studentInfoRepository.findAllByUserIsDeletedFalse().groupBy({ it.grade to it.classNumber }, { it.user })
        } else {
            emptyMap()
        }

        return rooms.map { room ->
            val grade = room.grade
            val classNumber = room.classNumber
            val classStudents = if (grade != null && classNumber != null) {
                studentsByClass[grade to classNumber].orEmpty()
            } else {
                null
            }
            toRoomResponse(room, displayNameByRoomId[room.id] ?: room.name, checkpointByRoomId[room.id], today, classStudents)
        }
    }

    private fun toRoomResponse(
        room: RoomEntity,
        name: String,
        checkpoint: AttendanceCheckpointEntity?,
        today: LocalDate,
        classStudents: List<UserEntity>?
    ): RoomResponse {
        val scheduledStudents = checkpoint?.let {
            studentScheduleRepository.findAllByRoomAndDayOfWeekAndCheckpoint(room, today.dayOfWeek, it).map { it.user }
        }.orEmpty()
        val users = (scheduledStudents + classStudents.orEmpty()).distinctBy { it.id }
        val typeNameByUserId = if (checkpoint != null && users.isNotEmpty()) {
            attendanceRepository.findAllByUsersAndCheckpointIdAndDate(users, checkpoint.id!!, today)
                .associate { it.user.id to it.type.name }
        } else {
            emptyMap()
        }

        val currentStudentCount = scheduledStudents.count { user ->
            val typeName = typeNameByUserId[user.id]
            typeName != null &&
                typeName != AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME &&
                typeName != AttendanceTypeEntity.OUTGOING_TYPE_NAME
        }
        return RoomResponse.of(room, name, currentStudentCount).copy(
            totalStudentCount = classStudents?.size,
            outSleepingCount = classStudents?.count { typeNameByUserId[it.id] == AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME },
            outgoingCount = classStudents?.count { typeNameByUserId[it.id] == AttendanceTypeEntity.OUTGOING_TYPE_NAME }
        )
    }
}
