package com.b.beep.domain.attendance.service

import com.b.beep.domain.absence.domain.entity.AbsenceEntity
import com.b.beep.domain.attendance.controller.dto.request.UpdateStatusRequest
import com.b.beep.domain.attendance.controller.dto.request.UpdateStatusesRequest
import com.b.beep.domain.attendance.controller.dto.response.AttendanceRoomResponse
import com.b.beep.domain.attendance.controller.dto.response.RoomAttendanceSummaryResponse
import com.b.beep.domain.attendance.domain.CheckpointResolver
import com.b.beep.domain.attendance.domain.RoomCheckpointResolver
import com.b.beep.domain.attendance.domain.entity.AttendanceEntity
import com.b.beep.domain.attendance.domain.entity.AttendanceSortModeDefaultEntity
import com.b.beep.domain.attendance.domain.entity.AttendanceSortModeEntity
import com.b.beep.domain.attendance.domain.entity.AttendanceTypeEntity
import com.b.beep.domain.attendance.error.AttendanceError
import com.b.beep.domain.attendance.repository.AttendanceQueryRepository
import com.b.beep.domain.attendance.repository.AttendanceRepository
import com.b.beep.domain.attendance.repository.AttendanceSortModeDefaultRepository
import com.b.beep.domain.attendance.repository.AttendanceSortModeRepository
import com.b.beep.domain.checkpoint.domain.entity.AttendanceCheckpointEntity
import com.b.beep.domain.checkpoint.repository.AttendanceCheckpointRepository
import com.b.beep.domain.event.domain.entity.EventEntity
import com.b.beep.domain.room.domain.entity.RoomEntity
import com.b.beep.domain.room.repository.RoomRepository
import com.b.beep.domain.user.domain.entity.StudentInfoEntity
import com.b.beep.domain.user.domain.entity.UserEntity
import com.b.beep.domain.user.domain.enums.UserRole
import com.b.beep.domain.user.repository.StudentInfoRepository
import com.b.beep.domain.user.repository.UserRepository
import com.b.beep.global.exception.CustomException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@ExtendWith(MockitoExtension::class)
@DisplayName("교사 출석 상태 변경")
class TeacherAttendanceServiceTest {

    @Mock private lateinit var studentInfoRepository: StudentInfoRepository
    @Mock private lateinit var attendanceRepository: AttendanceRepository
    @Mock private lateinit var checkpointResolver: CheckpointResolver
    @Mock private lateinit var checkpointRepository: AttendanceCheckpointRepository
    @Mock private lateinit var attendanceQueryRepository: AttendanceQueryRepository
    @Mock private lateinit var roomRepository: RoomRepository
    @Mock private lateinit var attendanceTypeService: AttendanceTypeService
    @Mock private lateinit var userRepository: UserRepository
    @Mock private lateinit var attendancePlacementService: AttendancePlacementService
    @Mock private lateinit var roomCheckpointResolver: RoomCheckpointResolver
    @Mock private lateinit var attendanceSortModeRepository: AttendanceSortModeRepository
    @Mock private lateinit var attendanceSortModeDefaultRepository: AttendanceSortModeDefaultRepository

    @InjectMocks private lateinit var service: TeacherAttendanceService

    private val date: LocalDate = LocalDate.of(2026, 8, 26)
    private val student = UserEntity(id = 11L, username = "s11", name = "김철수", role = UserRole.STUDENT)
    private val secondStudent = UserEntity(id = 12L, username = "s12", name = "이영희", role = UserRole.STUDENT)
    private val teacher = UserEntity(id = 500L, username = "t", name = "천준범", role = UserRole.TEACHER)
    private val notAttended =
        AttendanceTypeEntity(id = 3L, name = AttendanceTypeEntity.NOT_ATTENDED_TYPE_NAME)
    private val attended = AttendanceTypeEntity(id = 1L, name = "출석")
    private val studentInfo = StudentInfoEntity(
        id = 1L,
        user = student,
        grade = 1,
        classNumber = 2,
        num = 3
    )
    private val secondStudentInfo = StudentInfoEntity(user = secondStudent, grade = 1, classNumber = 2, num = 4)
    private val checkpoint = AttendanceCheckpointEntity(
        id = 1L, name = "8~9교시",
        startAt = LocalTime.of(16, 30), endAt = LocalTime.of(18, 59),
        attendanceStartAt = LocalTime.of(14, 0), attendanceEndAt = LocalTime.of(18, 39)
    )
    private val classroom = RoomEntity(id = 10L, name = "1-2", grade = 1, classNumber = 2)
    private val otherRoom = RoomEntity(id = 20L, name = "랩 13실")
    private val classroomType = AttendanceTypeEntity(id = 20L, name = AttendanceTypeEntity.CLASSROOM_STUDY_TYPE_NAME)
    private val afterSchoolType = AttendanceTypeEntity(id = 21L, name = AttendanceTypeEntity.AFTER_SCHOOL_TYPE_NAME)

    private fun placement(
        info: StudentInfoEntity,
        room: RoomEntity?,
        targetDate: LocalDate,
        status: AttendanceTypeEntity? = null,
        placementType: AttendanceTypeEntity = status ?: classroomType
    ) = AttendancePlacement(
        studentInfo = info,
        room = room,
        placementType = placementType,
        attendance = status?.let {
            AttendanceEntity(checkpoint = checkpoint, type = it, user = info.user, room = room, date = targetDate)
        }
    )

    private fun attendance(
        absence: AbsenceEntity? = null,
        event: EventEntity? = null
    ) = AttendanceEntity(
        id = 1L,
        checkpoint = checkpoint,
        type = AttendanceTypeEntity(id = 9L, name = "기타"),
        user = student,
        date = date,
        absence = absence,
        event = event
    )

    private fun revertToNotAttended(existing: AttendanceEntity) {
        `when`(userRepository.findByIdAndIsDeletedFalse(11L)).thenReturn(student)
        `when`(attendanceTypeService.getAttendanceTypeEntityById(3L)).thenReturn(notAttended)
        `when`(checkpointRepository.findById(1L)).thenReturn(java.util.Optional.of(checkpoint))
        `when`(attendanceRepository.findByCheckpointAndUserAndDate(checkpoint, student, date))
            .thenReturn(existing)

        service.updateStudentStatus(
            UpdateStatusRequest(userId = 11L, statusId = 3L, date = date, checkpointId = 1L)
        )
    }

    @Test
    @DisplayName("체크포인트가 없으면 학생 학년에 맞는 현재 교시에 저장한다")
    fun usesStudentGradeToResolveCurrentCheckpoint() {
        `when`(userRepository.findByIdAndIsDeletedFalse(11L)).thenReturn(student)
        `when`(attendanceTypeService.getAttendanceTypeEntityById(1L)).thenReturn(attended)
        `when`(studentInfoRepository.findByUser(student)).thenReturn(studentInfo)
        `when`(roomCheckpointResolver.getCurrentCheckpointOrNearest(date, null, 1)).thenReturn(checkpoint)

        service.updateStudentStatus(
            UpdateStatusRequest(userId = 11L, statusId = 1L, date = date)
        )

        verify(roomCheckpointResolver).getCurrentCheckpointOrNearest(date, null, 1)
        verify(checkpointResolver, never()).getCurrentCheckpointOrNearest()
        verify(attendanceRepository).findByCheckpointAndUserAndDate(checkpoint, student, date)
    }

    @Test
    @DisplayName("선택한 학생들만 동일한 출석 타입으로 변경한다")
    fun updatesSelectedStudentsWithSameType() {
        `when`(userRepository.findByIdAndIsDeletedFalse(11L)).thenReturn(student)
        `when`(userRepository.findByIdAndIsDeletedFalse(12L)).thenReturn(secondStudent)
        `when`(attendanceTypeService.getAttendanceTypeEntityById(1L)).thenReturn(attended)
        `when`(checkpointRepository.findById(1L)).thenReturn(java.util.Optional.of(checkpoint))

        service.updateStudentStatuses(
            UpdateStatusesRequest(
                userIds = listOf(11L, 12L, 11L),
                typeId = 1L,
                date = date,
                checkpointId = 1L
            )
        )

        val attendanceCaptor = argumentCaptor<AttendanceEntity>()
        verify(attendanceRepository, times(2)).save(attendanceCaptor.capture())
        assertEquals(setOf(11L, 12L), attendanceCaptor.allValues.map { it.user.id }.toSet())
        assertEquals(setOf(1L), attendanceCaptor.allValues.map { it.type.id }.toSet())
    }

    @Test
    fun `반별 현재 출석에서 미출석 학생의 배치 실과 타입을 반환한다`() {
        val users = listOf(student, secondStudent)
        `when`(roomCheckpointResolver.getCurrentCheckpointOrNearest(date, null, 1)).thenReturn(checkpoint)
        `when`(attendanceQueryRepository.findAllByFilters(date, checkpoint, grade = 1, classNumber = 2)).thenReturn(users)
        `when`(attendancePlacementService.resolvePlacements(users, date, checkpoint)).thenReturn(mapOf(
            student.id!! to placement(studentInfo, otherRoom, date, placementType = afterSchoolType),
            secondStudent.id!! to placement(secondStudentInfo, null, date)
        ))

        val result = service.getAttendances(date, null, null, null, grade = 1, classNumber = 2)

        assertEquals(AttendanceRoomResponse(otherRoom.id!!, otherRoom.name), result.first().room)
        assertEquals(afterSchoolType.name, result.first().typeName)
        assertNull(result.first().statuses.single().status)
        assertNull(result.last().room)
        assertNull(result.last().typeName)
        verifyNoInteractions(studentInfoRepository, attendanceRepository)
    }

    @Nested
    @DisplayName("실별 출석 조회")
    inner class RoomAttendance {
        private val today = LocalDate.now(ZoneId.of("Asia/Seoul"))

        @Test
        fun `기본 교실자습에서 재적 학생 기준으로 15명과 18명을 집계한다`() {
            val students = (1L..19L).map { id ->
                StudentInfoEntity(
                    user = UserEntity(id = id, username = "s$id", name = "학생 $id", role = UserRole.STUDENT),
                    grade = 1,
                    classNumber = if (id == 19L) 3 else 2,
                    num = id.toInt()
                )
            }
            val shifted = AttendanceTypeEntity(id = 22L, name = AttendanceTypeEntity.SHIFT_ATTEND_TYPE_NAME)
            val outSleeping = AttendanceTypeEntity(id = 23L, name = AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME)
            val outgoing = AttendanceTypeEntity(id = 24L, name = AttendanceTypeEntity.OUTGOING_TYPE_NAME)
            val placements = students.associate { info ->
                val status = when (info.num) {
                    16 -> shifted
                    17 -> outSleeping
                    18 -> outgoing
                    else -> classroomType
                }
                val room = if (info.num == 16) otherRoom else classroom
                info.user.id!! to placement(info, room, today, status)
            }
            stubRoomRead(placements)
            `when`(attendanceSortModeDefaultRepository.findAllByDayOfWeekAndCheckpointInAndTypeIsDeletedFalse(
                today.dayOfWeek, listOf(checkpoint)
            )).thenReturn(listOf(AttendanceSortModeDefaultEntity(
                dayOfWeek = today.dayOfWeek, checkpoint = checkpoint, grade = 1, type = classroomType
            )))

            val response = service.getRoomAttendance(classroom.id!!)

            assertEquals(today, response.date)
            assertEquals(checkpoint.id, response.checkpoint.id)
            assertEquals(RoomAttendanceSummaryResponse(15, 18, 1, 1, 1), response.summary)
            assertEquals(19, response.students.size)
            val movedStudent = response.students.first { it.userId == 16L }
            assertEquals(otherRoom.id, movedStudent.placementRoomId)
            assertEquals(otherRoom.name, movedStudent.placementRoomName)
            assertEquals(shifted.name, movedStudent.status?.name)
            assertFalse(movedStudent.canEdit)
            assertTrue(response.students.first { it.userId == 19L }.canEdit)
        }

        @Test
        fun `수동 스케줄이 방과후면 다른 실 학생을 표시하고 동아리면 실 명단만 반환한다`() {
            val sortMode = AttendanceSortModeEntity(date = today, checkpoint = checkpoint, grade = 1, type = afterSchoolType)
            stubRoomRead(mapOf(
                student.id!! to placement(studentInfo, otherRoom, today, placementType = afterSchoolType),
                secondStudent.id!! to placement(secondStudentInfo, classroom, today)
            ), listOf(sortMode))

            val afterSchool = service.getRoomAttendance(classroom.id!!)
            assertEquals(RoomAttendanceSummaryResponse(0, 2, 0, 0, 0), afterSchool.summary)
            val otherRoomStudent = afterSchool.students.first { it.userId == student.id }
            assertNull(otherRoomStudent.status)
            assertEquals(afterSchoolType.name, otherRoomStudent.placementType?.name)
            assertFalse(otherRoomStudent.canEdit)

            sortMode.type = AttendanceTypeEntity(id = 25L, name = AttendanceTypeEntity.CLUB_TYPE_NAME)
            val club = service.getRoomAttendance(classroom.id!!)
            assertNull(club.summary)
            assertEquals(secondStudent.id, club.students.single().userId)
            verifyNoInteractions(attendanceSortModeDefaultRepository)
        }

        private fun stubRoomRead(
            placements: Map<Long, AttendancePlacement>,
            sortModes: List<AttendanceSortModeEntity> = emptyList()
        ) {
            val users = placements.values.map { it.studentInfo!!.user }
            `when`(roomRepository.findByIdAndIsDeletedFalse(classroom.id!!)).thenReturn(classroom)
            `when`(roomCheckpointResolver.getCurrentCheckpointOrNearest(today, classroom, null)).thenReturn(checkpoint)
            `when`(attendanceSortModeRepository.findAllByDateAndCheckpoint(today, checkpoint)).thenReturn(sortModes)
            `when`(attendanceQueryRepository.findAllByFilters(date = today, checkpoint = checkpoint)).thenReturn(users)
            `when`(attendancePlacementService.resolvePlacements(users, today, checkpoint, sortModes)).thenReturn(placements)
        }
    }

    @Nested
    @DisplayName("실을 지정한 출석 상태 변경")
    inner class RoomStatusUpdates {

        @Test
        fun `다른 실로 이동한 학생의 단건 변경을 거절한다`() {
            `when`(userRepository.findByIdAndIsDeletedFalse(student.id!!)).thenReturn(student)
            `when`(roomRepository.findByIdAndIsDeletedFalse(classroom.id!!)).thenReturn(classroom)
            `when`(roomCheckpointResolver.getCurrentCheckpointOrNearest(date, classroom, null)).thenReturn(checkpoint)
            `when`(attendancePlacementService.resolvePlacements(listOf(student), date, checkpoint))
                .thenReturn(mapOf(student.id!! to placement(studentInfo, otherRoom, date)))

            val exception = assertThrows(CustomException::class.java) {
                service.updateStudentStatus(UpdateStatusRequest(student.id!!, attended.id!!, date, roomId = classroom.id))
            }

            assertEquals(AttendanceError.ROOM_PLACEMENT_CHANGED, exception.error)
            verifyNoInteractions(attendanceRepository)
        }

        @Test
        fun `일괄 요청에 다른 실 학생이 있으면 첫 학생도 저장하지 않는다`() {
            val first = placement(studentInfo, classroom, date, status = classroomType)
            val second = placement(secondStudentInfo, otherRoom, date, status = afterSchoolType)
            stubBatch(listOf(student, secondStudent), mapOf(student.id!! to first, secondStudent.id!! to second))

            val exception = assertThrows(CustomException::class.java) {
                service.updateStudentStatuses(UpdateStatusesRequest(
                    listOf(student.id!!, secondStudent.id!!), attended.id!!, date, checkpoint.id, classroom.id
                ))
            }

            assertEquals(AttendanceError.ROOM_PLACEMENT_CHANGED, exception.error)
            assertEquals(classroomType, first.attendance?.type)
            verifyNoInteractions(attendanceRepository)
        }

        @Test
        fun `같은 실 학생을 조회 기준 체크포인트로 한 번만 저장한다`() {
            stubBatch(listOf(student), mapOf(student.id!! to placement(studentInfo, classroom, date)))
            `when`(attendanceTypeService.getAttendanceTypeEntityById(attended.id!!)).thenReturn(attended)

            service.updateStudentStatuses(UpdateStatusesRequest(
                listOf(student.id!!, student.id!!), attended.id!!, date, checkpoint.id, classroom.id
            ))

            val saved = argumentCaptor<AttendanceEntity>()
            verify(attendanceRepository).save(saved.capture())
            assertEquals(student, saved.firstValue.user)
            assertEquals(checkpoint, saved.firstValue.checkpoint)
            assertEquals(date, saved.firstValue.date)
            assertEquals(attended, saved.firstValue.type)
        }

        private fun stubBatch(users: List<UserEntity>, placements: Map<Long, AttendancePlacement>) {
            `when`(userRepository.findAllByIdInAndIsDeletedFalse(users.map { it.id!! })).thenReturn(users)
            `when`(roomRepository.findByIdAndIsDeletedFalse(classroom.id!!)).thenReturn(classroom)
            `when`(checkpointRepository.findByIdAndIsDeletedFalse(checkpoint.id!!)).thenReturn(checkpoint)
            `when`(attendancePlacementService.resolvePlacements(users, date, checkpoint)).thenReturn(placements)
        }
    }

    @Nested
    @DisplayName("미출석으로 되돌릴 때")
    inner class RevertToNotAttended {

        @Test
        @DisplayName("행사에서 파생된 출석은 지우지 않는다")
        fun keepsEventDerivedAttendance() {
            val derived = attendance(
                event = EventEntity(id = 7L, name = "체육대회", date = date, createdBy = teacher)
            )

            revertToNotAttended(derived)

            verify(attendanceRepository, never()).delete(derived)
        }

        @Test
        @DisplayName("외박에서 파생된 출석은 지우지 않는다")
        fun keepsAbsenceDerivedAttendance() {
            val derived = attendance(
                absence = AbsenceEntity(
                    id = 5L, startDate = date, endDate = date, reason = "외박",
                    type = AttendanceTypeEntity(id = 4L, name = "외박")
                )
            )

            revertToNotAttended(derived)

            verify(attendanceRepository, never()).delete(derived)
        }

        @Test
        @DisplayName("학생이 직접 찍은 출석은 지운다")
        fun deletesSelfMadeAttendance() {
            val own = attendance()

            revertToNotAttended(own)

            verify(attendanceRepository).delete(own)
        }
    }
}
