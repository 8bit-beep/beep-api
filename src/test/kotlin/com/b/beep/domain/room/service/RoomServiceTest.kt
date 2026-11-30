package com.b.beep.domain.room.service

import com.b.beep.domain.attendance.domain.RoomCheckpointResolver
import com.b.beep.domain.attendance.domain.entity.AttendanceEntity
import com.b.beep.domain.attendance.domain.entity.AttendanceTypeEntity
import com.b.beep.domain.attendance.repository.AttendanceRepository
import com.b.beep.domain.checkpoint.domain.entity.AttendanceCheckpointEntity
import com.b.beep.domain.room.controller.RoomController
import com.b.beep.domain.room.controller.dto.request.CreateRoomRequest
import com.b.beep.domain.room.controller.dto.request.UpdateRoomRequest
import com.b.beep.domain.room.domain.RoomClubNameResolver
import com.b.beep.domain.room.domain.entity.RoomEntity
import com.b.beep.domain.room.error.RoomError
import com.b.beep.domain.room.repository.RoomRepository
import com.b.beep.domain.user.domain.entity.StudentInfoEntity
import com.b.beep.domain.user.domain.entity.StudentScheduleEntity
import com.b.beep.domain.user.domain.entity.UserEntity
import com.b.beep.domain.user.domain.enums.UserRole
import com.b.beep.domain.user.repository.StudentInfoRepository
import com.b.beep.domain.user.repository.StudentScheduleRepository
import com.b.beep.global.exception.CustomException
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Spy
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.Mockito.`when`
import org.mockito.kotlin.*
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

@ExtendWith(MockitoExtension::class)
class RoomServiceTest {

    @Mock
    private lateinit var roomRepository: RoomRepository

    @Mock
    private lateinit var roomCheckpointResolver: RoomCheckpointResolver

    @Mock
    private lateinit var studentScheduleRepository: StudentScheduleRepository

    @Mock
    private lateinit var attendanceRepository: AttendanceRepository

    @Mock
    private lateinit var roomClubNameResolver: RoomClubNameResolver

    @Mock
    private lateinit var studentInfoRepository: StudentInfoRepository

    @Spy
    private var beaconService = BeaconService()

    @InjectMocks
    private lateinit var roomService: RoomService

    private fun createCheckpoint(id: Long = 1L) = AttendanceCheckpointEntity(
        id = id,
        name = "1교시",
        startAt = LocalTime.of(9, 0),
        endAt = LocalTime.of(12, 0),
        attendanceStartAt = LocalTime.of(9, 0),
        attendanceEndAt = LocalTime.of(9, 20)
    )

    private fun createStudent(id: Long) = UserEntity(id = id, username = "student$id", name = "Student$id", role = UserRole.STUDENT)

    private fun createRoomEntity(
        id: Long = 1L,
        name: String = "Room A",
        grade: Int? = 1,
        classNumber: Int? = 1,
        floor: Int? = 1,
        clubName: String? = null,
        beaconUuid: String? = null,
        beaconMajor: Int? = null,
        beaconMinor: Int? = null
    ) = RoomEntity(
        id = id,
        name = name,
        grade = grade,
        classNumber = classNumber,
        floor = floor,
        clubName = clubName,
        beaconUuid = beaconUuid,
        beaconMajor = beaconMajor,
        beaconMinor = beaconMinor
    )


    @Nested
    @DisplayName("createRoom")
    inner class CreateRoom {

        @Test
        @DisplayName("성공")
        fun success() {
            val request = CreateRoomRequest(name = "Room A", grade = 1, classNumber = 1, floor = 1)
            val savedRoom = createRoomEntity()

            `when`(roomRepository.existsByNameAndIsDeletedFalse(request.name)).thenReturn(false)
            `when`(roomRepository.save(any<RoomEntity>())).thenReturn(savedRoom)

            val result = roomService.createRoom(request)

            assertEquals("Room A", result.name)
            verify(roomRepository).existsByNameAndIsDeletedFalse(request.name)
            verify(roomRepository).save(any<RoomEntity>())
        }

        @Test
        @DisplayName("동아리명은 실제 이름과 함께 그대로 저장 및 반환된다")
        fun clubName() {
            val request = CreateRoomRequest(name = "Room A", grade = 1, classNumber = 1, floor = 1, clubName = "밴드부")
            val savedRoom = createRoomEntity(clubName = "밴드부")

            `when`(roomRepository.existsByNameAndIsDeletedFalse(request.name)).thenReturn(false)
            `when`(roomRepository.save(any<RoomEntity>())).thenReturn(savedRoom)

            val result = roomService.createRoom(request)

            assertEquals("Room A", result.name)
            assertEquals("밴드부", result.clubName)
        }

        @Test
        @DisplayName("중복 이름 시 예외")
        fun duplicateName_throwsException() {
            val request = CreateRoomRequest(name = "Room A", grade = 1, classNumber = 1, floor = 1)

            `when`(roomRepository.existsByNameAndIsDeletedFalse(request.name)).thenReturn(true)

            val exception = assertThrows(CustomException::class.java) {
                roomService.createRoom(request)
            }

            assertEquals(RoomError.ROOM_ALREADY_EXISTS, exception.error)
            verify(roomRepository, never()).save(any<RoomEntity>())
        }
    }

    @Nested
    @DisplayName("getRooms")
    inner class GetRooms {

        @Test
        @DisplayName("목록과 상세에서 교실 스케줄 밖 학생도 재적 인원과 외박·외출에 집계한다")
        fun countsAllClassStudentsInListAndDetail() {
            val room = createRoomEntity()
            val checkpoint = createCheckpoint()
            val today = LocalDate.now()
            val types = listOf(
                AttendanceTypeEntity(id = 1L, name = AttendanceTypeEntity.CLASSROOM_STUDY_TYPE_NAME),
                AttendanceTypeEntity(id = 2L, name = AttendanceTypeEntity.CLUB_TYPE_NAME),
                AttendanceTypeEntity(id = 3L, name = AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME),
                AttendanceTypeEntity(id = 4L, name = AttendanceTypeEntity.OUTGOING_TYPE_NAME)
            )
            val students = (1L..5L).map { createStudent(it) }
            val roster = students.mapIndexed { index, user ->
                StudentInfoEntity(user = user, grade = 1, classNumber = 1, num = index + 1)
            }
            val scheduledStudents = listOf(students[0], students[1], students[4])
            val schedules = scheduledStudents.map { student ->
                StudentScheduleEntity(
                    user = student,
                    dayOfWeek = today.dayOfWeek,
                    checkpoint = checkpoint,
                    type = types.first(),
                    room = room
                )
            }
            val attendances = students.zip(types).map { (student, type) ->
                AttendanceEntity(checkpoint = checkpoint, type = type, user = student, room = room, date = today)
            }

            `when`(roomRepository.findAllByIsDeletedFalse()).thenReturn(listOf(room))
            `when`(roomRepository.findByIdAndIsDeletedFalse(room.id!!)).thenReturn(room)
            `when`(studentInfoRepository.findAllByUserIsDeletedFalse()).thenReturn(roster)
            `when`(roomCheckpointResolver.getCurrentCheckpoints(any(), eq(listOf(room))))
                .thenReturn(mapOf(room.id!! to checkpoint))
            `when`(roomClubNameResolver.resolveDisplayNames(any(), any())).thenReturn(mapOf(room.id!! to room.name))
            `when`(studentScheduleRepository.findAllByRoomAndDayOfWeekAndCheckpoint(eq(room), any(), eq(checkpoint)))
                .thenReturn(schedules)
            val users = (scheduledStudents + students).distinct()
            `when`(attendanceRepository.findAllByUsersAndCheckpointIdAndDate(eq(users), eq(checkpoint.id!!), any()))
                .thenReturn(attendances)

            val fromList = roomService.getRooms().single()
            val fromDetail = roomService.getRoom(room.id!!)

            assertEquals(fromList, fromDetail)
            assertEquals(2, fromList.currentStudentCount)
            assertEquals(5, fromList.totalStudentCount)
            assertEquals(1, fromList.outSleepingCount)
            assertEquals(1, fromList.outgoingCount)
        }

        @Test
        @DisplayName("목록 조회")
        fun success() {
            val rooms = listOf(
                createRoomEntity(id = 1L, name = "Room A"),
                createRoomEntity(id = 2L, name = "Room B")
            )

            `when`(roomRepository.findAllByIsDeletedFalse()).thenReturn(rooms)
            `when`(roomCheckpointResolver.getCurrentCheckpoints(any(), eq(rooms))).thenReturn(emptyMap())
            `when`(roomClubNameResolver.resolveDisplayNames(any(), any()))
                .thenReturn(rooms.associate { it.id!! to it.name })

            val result = roomService.getRooms()

            assertEquals(2, result.size)
            assertEquals("Room A", result[0].name)
            assertEquals("Room B", result[1].name)
        }

        @Test
        @DisplayName("전체 실 목록에 등록 여부와 관계없이 모든 활성 실을 반환한다")
        fun includesAllRoomsWithoutBeaconField() {
            val registered = createRoomEntity(
                id = 1L, name = "1-1", beaconUuid = "e2c56db5-dffb-48d2-b060-d0f5a71096e0",
                beaconMajor = 1, beaconMinor = 1
            )
            val unregistered = createRoomEntity(id = 2L, name = "1-2")
            val sharedRoom = createRoomEntity(id = 3L, name = "공용실", grade = null, classNumber = null)
            `when`(roomRepository.findAllByIsDeletedFalse()).thenReturn(listOf(sharedRoom, unregistered, registered))
            val mockMvc = MockMvcBuilders.standaloneSetup(RoomController(roomService)).build()

            mockMvc.perform(get("/rooms"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$[*].id", contains(1, 2, 3)))
                .andExpect(jsonPath("$[*].beacon").doesNotHaveJsonPath())
        }

        @Test
        @DisplayName("빈 목록")
        fun emptyList() {
            `when`(roomRepository.findAllByIsDeletedFalse()).thenReturn(emptyList<RoomEntity>())
            `when`(roomClubNameResolver.resolveDisplayNames(any(), any())).thenReturn(emptyMap<Long, String>())

            val result = roomService.getRooms()

            assertTrue(result.isEmpty())
        }

        @Test
        @DisplayName("동아리 시간에는 리졸버가 반환한 동아리명을 사용한다")
        fun clubName() {
            val room = createRoomEntity(id = 1L, name = "1-2", clubName = "밴드부")

            `when`(roomRepository.findAllByIsDeletedFalse()).thenReturn(listOf(room))
            `when`(roomClubNameResolver.resolveDisplayNames(any(), any())).thenReturn(mapOf(1L to "밴드부"))

            val result = roomService.getRooms()

            assertEquals("밴드부", result[0].name)
        }
    }

    @Nested
    @DisplayName("getBeaconRooms")
    inner class GetBeaconRooms {
        @Test
        @DisplayName("유효한 비콘이 등록된 반을 학년과 반 및 실 ID 순으로 반환한다")
        fun returnsRegisteredClassroomsInOrder() {
            val uuid = "E2C56DB5-DFFB-48D2-B060-D0F5A71096E0"
            val rooms = listOf(
                createRoomEntity(id = 1L, name = "2-1", grade = 2, beaconUuid = uuid, beaconMajor = 1, beaconMinor = 0),
                createRoomEntity(id = 5L, name = "1-2 별관", classNumber = 2, beaconUuid = uuid, beaconMajor = 1, beaconMinor = 5),
                createRoomEntity(id = 3L, name = "1-2", classNumber = 2, beaconUuid = uuid, beaconMajor = 0, beaconMinor = 65_535),
                createRoomEntity(id = 4L, name = "1-1", beaconUuid = uuid, beaconMajor = 1, beaconMinor = 4),
                createRoomEntity(id = 6L, name = "1-3"),
                createRoomEntity(id = 7L, name = "1-4", beaconUuid = uuid, beaconMajor = 1),
                createRoomEntity(id = 8L, name = "1-5", beaconUuid = "1-1-1-1-1", beaconMajor = 1, beaconMinor = 8),
                createRoomEntity(id = 9L, name = "1-6", beaconUuid = uuid, beaconMajor = 65_536, beaconMinor = 9),
            )
            `when`(roomRepository.findAllByGradeIsNotNullAndClassNumberIsNotNullAndIsDeletedFalse()).thenReturn(rooms)
            val mockMvc = MockMvcBuilders.standaloneSetup(RoomController(roomService)).build()

            mockMvc.perform(get("/rooms/beacons"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$[*].id", contains(4, 3, 5, 1)))
                .andExpect(jsonPath("$[1].name").value("1-2"))
                .andExpect(jsonPath("$[1].grade").value(1))
                .andExpect(jsonPath("$[1].classNumber").value(2))
                .andExpect(jsonPath("$[1].beacon.uuid").value("e2c56db5-dffb-48d2-b060-d0f5a71096e0"))
                .andExpect(jsonPath("$[1].beacon.major").value(0))
                .andExpect(jsonPath("$[1].beacon.minor").value(65_535))
                .andExpect(jsonPath("$[3].beacon.minor").value(0))
        }

        @Test
        @DisplayName("등록 반이 없으면 빈 배열을 반환한다")
        fun returnsEmptyArrayWithoutRegisteredRooms() {
            `when`(roomRepository.findAllByGradeIsNotNullAndClassNumberIsNotNullAndIsDeletedFalse())
                .thenReturn(listOf(createRoomEntity()))
            val mockMvc = MockMvcBuilders.standaloneSetup(RoomController(roomService)).build()

            mockMvc.perform(get("/rooms/beacons"))
                .andExpect(status().isOk)
                .andExpect(content().json("[]"))
        }
    }

    @Nested
    @DisplayName("getRoom")
    inner class GetRoom {

        @Test
        @DisplayName("성공")
        fun success() {
            val room = createRoomEntity()

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomClubNameResolver.resolveDisplayNames(any(), any())).thenReturn(mapOf(1L to "Room A"))

            val result = roomService.getRoom(1L)

            assertEquals("Room A", result.name)
        }

        @Test
        @DisplayName("동아리 시간에는 리졸버가 반환한 동아리명을 사용한다")
        fun clubName() {
            val room = createRoomEntity(id = 1L, name = "1-2", clubName = "밴드부")

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomClubNameResolver.resolveDisplayNames(any(), any())).thenReturn(mapOf(1L to "밴드부"))

            val result = roomService.getRoom(1L)

            assertEquals("밴드부", result.name)
        }

        @Test
        @DisplayName("없으면 예외")
        fun notFound_throwsException() {
            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(null)

            val exception = assertThrows(CustomException::class.java) {
                roomService.getRoom(1L)
            }

            assertEquals(RoomError.ROOM_NOT_FOUND, exception.error)
        }

        @ParameterizedTest
        @ValueSource(strings = ["동아리", "나르샤", "방과후", "실이동", "교내 행사", "결석", "사용자 지정 상태"])
        @DisplayName("현재 학생 수 - 교실자습 외에도 외박·외출이 아닌 상태는 포함한다")
        fun currentStudentCount_includesOtherAttendanceTypes(typeName: String) {
            val room = createRoomEntity()
            val checkpoint = createCheckpoint()
            val classroomStudyType = AttendanceTypeEntity(id = 1L, name = AttendanceTypeEntity.CLASSROOM_STUDY_TYPE_NAME)
            val otherType = AttendanceTypeEntity(id = 2L, name = typeName)
            val student1 = createStudent(1L)
            val student2 = createStudent(2L)
            val schedules = listOf(
                StudentScheduleEntity(user = student1, dayOfWeek = DayOfWeek.MONDAY, checkpoint = checkpoint, type = classroomStudyType, room = room),
                StudentScheduleEntity(user = student2, dayOfWeek = DayOfWeek.MONDAY, checkpoint = checkpoint, type = classroomStudyType, room = room)
            )
            val attendances = listOf(
                AttendanceEntity(checkpoint = checkpoint, type = classroomStudyType, user = student1, room = room, date = LocalDate.now()),
                AttendanceEntity(checkpoint = checkpoint, type = otherType, user = student2, room = room, date = LocalDate.now())
            )

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomCheckpointResolver.getCurrentCheckpoints(any(), eq(listOf(room)))).thenReturn(mapOf(room.id!! to checkpoint))
            `when`(studentScheduleRepository.findAllByRoomAndDayOfWeekAndCheckpoint(eq(room), any(), eq(checkpoint))).thenReturn(schedules)
            `when`(attendanceRepository.findAllByUsersAndCheckpointIdAndDate(any(), eq(checkpoint.id!!), any())).thenReturn(attendances)

            val result = roomService.getRoom(1L)

            assertEquals(2, result.currentStudentCount)
        }

        @ParameterizedTest
        @ValueSource(strings = ["외박", "외출"])
        @DisplayName("현재 학생 수 - 외박·외출 상태는 제외한다")
        fun currentStudentCount_excludesOutSleepingAndOutgoing(typeName: String) {
            val room = createRoomEntity()
            val checkpoint = createCheckpoint()
            val classroomStudyType = AttendanceTypeEntity(id = 1L, name = AttendanceTypeEntity.CLASSROOM_STUDY_TYPE_NAME)
            val excludedType = AttendanceTypeEntity(id = 2L, name = typeName)
            val student1 = createStudent(1L)
            val student2 = createStudent(2L)
            val schedules = listOf(
                StudentScheduleEntity(user = student1, dayOfWeek = DayOfWeek.MONDAY, checkpoint = checkpoint, type = classroomStudyType, room = room),
                StudentScheduleEntity(user = student2, dayOfWeek = DayOfWeek.MONDAY, checkpoint = checkpoint, type = classroomStudyType, room = room)
            )
            val attendances = listOf(
                AttendanceEntity(checkpoint = checkpoint, type = classroomStudyType, user = student1, room = room, date = LocalDate.now()),
                AttendanceEntity(checkpoint = checkpoint, type = excludedType, user = student2, room = room, date = LocalDate.now())
            )

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomCheckpointResolver.getCurrentCheckpoints(any(), eq(listOf(room))))
                .thenReturn(mapOf(room.id!! to checkpoint))
            `when`(studentScheduleRepository.findAllByRoomAndDayOfWeekAndCheckpoint(eq(room), any(), eq(checkpoint)))
                .thenReturn(schedules)
            `when`(attendanceRepository.findAllByUsersAndCheckpointIdAndDate(any(), eq(checkpoint.id!!), any()))
                .thenReturn(attendances)

            val result = roomService.getRoom(1L)

            assertEquals(1, result.currentStudentCount)
        }

        @Test
        @DisplayName("현재 학생 수 - 출석 기록 없는 학생(미출석)은 제외")
        fun currentStudentCount_noAttendanceRecordExcluded() {
            val room = createRoomEntity()
            val checkpoint = createCheckpoint()
            val classroomStudyType = AttendanceTypeEntity(id = 1L, name = AttendanceTypeEntity.CLASSROOM_STUDY_TYPE_NAME)
            val student1 = createStudent(1L)
            val schedules = listOf(
                StudentScheduleEntity(user = student1, dayOfWeek = DayOfWeek.MONDAY, checkpoint = checkpoint, type = classroomStudyType, room = room)
            )

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomCheckpointResolver.getCurrentCheckpoints(any(), eq(listOf(room)))).thenReturn(mapOf(room.id!! to checkpoint))
            `when`(studentScheduleRepository.findAllByRoomAndDayOfWeekAndCheckpoint(eq(room), any(), eq(checkpoint))).thenReturn(schedules)
            `when`(attendanceRepository.findAllByUsersAndCheckpointIdAndDate(any(), eq(checkpoint.id!!), any())).thenReturn(emptyList())

            val result = roomService.getRoom(1L)

            assertEquals(0, result.currentStudentCount)
        }

        @Test
        @DisplayName("현재 학생 수 - 현재 체크포인트 없으면 0")
        fun currentStudentCount_noCurrentCheckpoint_zero() {
            val room = createRoomEntity()

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomCheckpointResolver.getCurrentCheckpoints(any(), eq(listOf(room)))).thenReturn(emptyMap())

            val result = roomService.getRoom(1L)

            assertEquals(0, result.currentStudentCount)
        }
    }

    @Nested
    @DisplayName("updateRoom")
    inner class UpdateRoom {

        @Test
        @DisplayName("성공 - 같은 이름")
        fun success_sameName() {
            val room = createRoomEntity()
            val request = UpdateRoomRequest(name = "Room A", grade = 2, classNumber = 2, floor = 2)

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)

            val result = roomService.updateRoom(1L, request)

            assertEquals("Room A", result.name)
            assertEquals(2, result.grade)
            verify(roomRepository, never()).existsByNameAndIsDeletedFalse(any())
        }

        @Test
        @DisplayName("성공 - 새 이름")
        fun success_newName() {
            val room = createRoomEntity()
            val request = UpdateRoomRequest(name = "Room B", grade = 1, classNumber = 1, floor = 1)

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomRepository.existsByNameAndIsDeletedFalse("Room B")).thenReturn(false)

            val result = roomService.updateRoom(1L, request)

            assertEquals("Room B", result.name)
        }

        @Test
        @DisplayName("중복 이름 시 예외")
        fun duplicateName_throwsException() {
            val room = createRoomEntity()
            val request = UpdateRoomRequest(name = "Room B", grade = 1, classNumber = 1, floor = 1)

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)
            `when`(roomRepository.existsByNameAndIsDeletedFalse("Room B")).thenReturn(true)

            val exception = assertThrows(CustomException::class.java) {
                roomService.updateRoom(1L, request)
            }

            assertEquals(RoomError.ROOM_ALREADY_EXISTS, exception.error)
        }

        @Test
        @DisplayName("없으면 예외")
        fun notFound_throwsException() {
            val request = UpdateRoomRequest(name = "Room B", grade = 1, classNumber = 1, floor = 1)

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(null)

            val exception = assertThrows(CustomException::class.java) {
                roomService.updateRoom(1L, request)
            }

            assertEquals(RoomError.ROOM_NOT_FOUND, exception.error)
        }
    }

    @Nested
    @DisplayName("deleteRoom")
    inner class DeleteRoom {

        @Test
        @DisplayName("성공")
        fun success() {
            val room = createRoomEntity()

            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(room)

            roomService.deleteRoom(1L)

            assertTrue(room.isDeleted)
        }

        @Test
        @DisplayName("없으면 예외")
        fun notFound_throwsException() {
            `when`(roomRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(null)

            val exception = assertThrows(CustomException::class.java) {
                roomService.deleteRoom(1L)
            }

            assertEquals(RoomError.ROOM_NOT_FOUND, exception.error)
        }
    }
}
