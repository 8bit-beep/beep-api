package com.b.beep.domain.absence.repository

import com.b.beep.domain.absence.domain.entity.AbsenceEntity
import com.b.beep.domain.absence.domain.entity.AbsenceUserEntity
import com.b.beep.domain.attendance.domain.entity.AttendanceEntity
import com.b.beep.domain.attendance.domain.entity.AttendanceTypeEntity
import com.b.beep.domain.checkpoint.domain.entity.AttendanceCheckpointEntity
import com.b.beep.domain.user.domain.entity.StudentInfoEntity
import com.b.beep.domain.user.domain.entity.UserEntity
import com.b.beep.domain.user.domain.enums.UserRole
import com.b.beep.global.common.entity.BaseEntity
import com.b.beep.global.config.QueryDslConfig
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.context.annotation.Import
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@DataJpaTest(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:out-sleeping;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
    ]
)
@Import(QueryDslConfig::class, OutSleepingQueryRepository::class)
class OutSleepingQueryRepositoryTest(
    @Autowired private val repository: OutSleepingQueryRepository,
    @Autowired private val absenceRepository: AbsenceRepository,
    @Autowired private val entityManager: EntityManager,
) {
    private val types = setOf("외박", "외출")

    @Test
    fun `외박 등록과 수동 외박 출석을 학생별로 중복 없이 조회한다`() {
        val date = LocalDate.of(2026, 5, 20)
        val outSleepingType = saveType(AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME)
        val firstCheckpoint = saveCheckpoint("1차")
        val secondCheckpoint = saveCheckpoint("2차")
        val manualStudent = saveStudent(null, "수동 학생", grade = 1, room = 2, number = 3)
        val managedStudent = saveStudent("managed-public-id", "등록 학생", grade = 2, room = 1, number = 4)
        val duplicatedStudent = saveStudent("duplicated-public-id", "중복 학생", grade = 3, room = 1, number = 1)

        saveAttendance(manualStudent, firstCheckpoint, outSleepingType, date)
        saveAttendance(manualStudent, secondCheckpoint, outSleepingType, date)
        saveAbsence(
            managedStudent,
            outSleepingType,
            date.minusDays(1),
            date.plusDays(1),
            reason = "가정 사유",
        )
        saveAbsence(duplicatedStudent, outSleepingType, date, date, reason = "개인 사유")
        saveAttendance(duplicatedStudent, firstCheckpoint, outSleepingType, date)
        entityManager.flush()

        val result = repository.findAll(date)
        val attendanceRows = repository.findAttendanceAbsences(date, types, includeWithdrawn = false)

        assertThat(result).containsExactly(
            OutSleepingQueryResult(null, "일반 외박", "수동 학생", 1, 2, 3, date, date),
            OutSleepingQueryResult(
                "managed-public-id",
                "가정 사유",
                "등록 학생",
                2,
                1,
                4,
                date.minusDays(1),
                date.plusDays(1),
            ),
            OutSleepingQueryResult(
                "duplicated-public-id",
                "개인 사유",
                "중복 학생",
                3,
                1,
                1,
                date,
                date,
            ),
        )
        assertThat(attendanceRows.map { it.user.id }).containsExactly(manualStudent.id)
    }

    @Test
    fun `조회 조건에 맞지 않는 외박 등록과 출석은 제외한다`() {
        val date = LocalDate.of(2026, 5, 20)
        val outSleepingType = saveType(AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME)
        val otherType = saveType("외출")
        val checkpoint = saveCheckpoint("저녁")

        saveAbsence(
            saveStudent("expired", "기간 종료", 1, 1, 1),
            outSleepingType,
            date.minusDays(2),
            date.minusDays(1),
        )
        saveAbsence(
            saveStudent("deleted-absence", "삭제 등록", 1, 1, 2),
            outSleepingType,
            date,
            date,
            isDeleted = true,
        )
        saveAbsence(
            saveStudent("other-absence", "다른 등록", 1, 1, 3),
            otherType,
            date,
            date,
        )
        saveAbsence(
            saveStudent("deleted-user", "삭제 학생", 1, 1, 4, isDeleted = true),
            outSleepingType,
            date,
            date,
        )
        saveAttendance(
            saveStudent("other-date", "다른 날짜", 1, 1, 5),
            checkpoint,
            outSleepingType,
            date.minusDays(1),
        )
        saveAttendance(
            saveStudent("other-attendance", "다른 출석", 1, 1, 6),
            checkpoint,
            otherType,
            date,
        )
        val studentWithoutInfo = saveUser("no-info", "학적 없음", UserRole.STUDENT)
        saveAttendance(studentWithoutInfo, checkpoint, outSleepingType, date)
        val teacher = saveUser("teacher", "교사", UserRole.TEACHER)
        saveStudentInfo(teacher, 1, 1, 7)
        saveAttendance(teacher, checkpoint, outSleepingType, date)
        entityManager.flush()

        assertThat(repository.findAll(date)).isEmpty()
        val rows = repository.findAttendanceAbsences(date, types, includeWithdrawn = true)
        assertThat(rows.map { it.user.name to it.type.name }).containsExactly("다른 출석" to "외출")
    }

    @Test
    fun `외출 등록이 있으면 같은 외출 출석만 제외하고 외박 출석은 유지한다`() {
        val date = LocalDate.of(2026, 5, 20)
        val outSleepingType = saveType(AttendanceTypeEntity.OUT_SLEEPING_TYPE_NAME)
        val otherType = saveType("외출")
        val checkpoint = saveCheckpoint("저녁")
        val student = saveStudent("registered", "등록 학생", 1, 1, 1)

        saveAbsence(student, otherType, date, date)
        saveAttendance(student, checkpoint, outSleepingType, date)
        saveAttendance(student, saveCheckpoint("외출 교시"), otherType, date)
        entityManager.flush()

        val rows = repository.findAttendanceAbsences(date, types, includeWithdrawn = false)
        assertThat(rows.map { it.type.name }).containsExactly("외박")
    }

    @Test
    fun `여러 체크포인트의 외박과 외출을 학생과 유형별로 한 건씩 조회한다`() {
        val date = LocalDate.of(2026, 5, 20)
        val student = saveStudent("manual", "수동 학생", 1, 1, 1)
        val outgoing = saveType("외출")
        saveAttendance(student, saveCheckpoint("1차"), outgoing, date)
        saveAttendance(student, saveCheckpoint("2차"), outgoing, date)
        saveAttendance(student, saveCheckpoint("3차"), saveType("외박"), date)
        saveAttendance(student, saveCheckpoint("4차"), saveType("교실자습"), date)
        saveAbsence(student, outgoing, date, date, isDeleted = true)
        saveAbsence(student, outgoing, date.minusDays(1), date.minusDays(1))
        entityManager.flush()
        entityManager.clear()

        val rows = repository.findAttendanceAbsences(date, types, includeWithdrawn = false)
        assertThat(rows.map { it.type.name }).containsExactlyInAnyOrder("외박", "외출")
        assertThat(rows.map { it.studentInfo.user.id }).containsOnly(student.id)
        assertThat(repository.findAll(date).map { it.studentName }).containsExactly("수동 학생")
    }

    @Test
    fun `자퇴생은 과거 조회에서 해당 날짜의 외박 외출 출석이 있을 때만 포함한다`() {
        val date = LocalDate.of(2026, 5, 20)
        val student = saveStudent("left", "자퇴 학생", 2, 1, 1, isDeleted = true)
        saveAttendance(student, saveCheckpoint("저녁"), saveType("외박"), date)

        assertThat(repository.findAttendanceAbsences(date, types, includeWithdrawn = false)).isEmpty()
        assertThat(repository.findAttendanceAbsences(date, types, includeWithdrawn = true).single().user.id)
            .isEqualTo(student.id)
        assertThat(repository.findAttendanceAbsences(date.plusDays(1), types, includeWithdrawn = true)).isEmpty()
        assertThat(repository.findAll(date)).isEmpty()
    }

    @Test
    fun `날짜별 등록 조회는 시작일과 종료일을 포함하고 삭제된 등록과 다른 유형은 제외한다`() {
        val date = LocalDate.of(2026, 5, 20)
        val student = saveStudent("managed", "등록 학생", 1, 1, 1)
        val overnight = saveType("외박")
        val outgoing = saveType("외출")
        saveAbsence(student, overnight, date.minusDays(1), date)
        saveAbsence(student, outgoing, date, date.plusDays(1))
        saveAbsence(student, overnight, date, date, isDeleted = true)
        saveAbsence(student, outgoing, date.minusDays(2), date.minusDays(1))
        saveAbsence(student, overnight, date.plusDays(1), date.plusDays(2))
        saveAbsence(student, saveType("기타"), date, date)

        val rows = absenceRepository.findActiveByDateAndTypes(date, types)
        assertThat(rows.map { it.type.name }).containsExactlyInAnyOrder("외박", "외출")
    }

    private fun saveStudent(
        publicId: String?,
        name: String,
        grade: Int,
        room: Int,
        number: Int,
        isDeleted: Boolean = false,
    ): UserEntity {
        val user = saveUser(publicId, name, UserRole.STUDENT, isDeleted)
        saveStudentInfo(user, grade, room, number)
        return user
    }

    private fun saveUser(
        publicId: String?,
        name: String,
        role: UserRole,
        isDeleted: Boolean = false,
    ): UserEntity {
        val suffix = publicId ?: name
        return persist(
            withAudit(
                UserEntity(
                    publicId = publicId,
                    username = "user-$suffix",
                    name = name,
                    role = role,
                    isDeleted = isDeleted,
                )
            )
        )
    }

    private fun saveStudentInfo(user: UserEntity, grade: Int, room: Int, number: Int) {
        entityManager.persist(
            StudentInfoEntity(
                user = user,
                grade = grade,
                classNumber = room,
                num = number,
            )
        )
    }

    private fun saveType(name: String): AttendanceTypeEntity = persist(AttendanceTypeEntity(name = name))

    private fun saveCheckpoint(name: String): AttendanceCheckpointEntity = persist(
        AttendanceCheckpointEntity(
            name = name,
            startAt = LocalTime.of(20, 0),
            endAt = LocalTime.of(21, 0),
            attendanceStartAt = LocalTime.of(19, 50),
            attendanceEndAt = LocalTime.of(20, 10),
        )
    )

    private fun saveAbsence(
        user: UserEntity,
        type: AttendanceTypeEntity,
        startDate: LocalDate,
        endDate: LocalDate,
        isDeleted: Boolean = false,
        reason: String = "테스트",
    ) {
        val absence = persist(
            withAudit(
                AbsenceEntity(
                    startDate = startDate,
                    endDate = endDate,
                    reason = reason,
                    type = type,
                    isDeleted = isDeleted,
                )
            )
        )
        entityManager.persist(AbsenceUserEntity(user = user, absence = absence))
    }

    private fun saveAttendance(
        user: UserEntity,
        checkpoint: AttendanceCheckpointEntity,
        type: AttendanceTypeEntity,
        date: LocalDate,
    ) {
        entityManager.persist(
            withAudit(
                AttendanceEntity(
                    checkpoint = checkpoint,
                    type = type,
                    user = user,
                    date = date,
                )
            )
        )
    }

    private fun <T : BaseEntity> withAudit(entity: T): T = entity.apply {
        createdAt = LocalDateTime.now()
        updatedAt = LocalDateTime.now()
    }

    private fun <T : Any> persist(entity: T): T {
        entityManager.persist(entity)
        return entity
    }
}
