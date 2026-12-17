package com.b.beep.domain.absence.repository

import com.b.beep.domain.absence.domain.entity.AbsenceEntity
import org.springframework.data.repository.query.Param
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate

interface AbsenceRepository : JpaRepository<AbsenceEntity, Long> {
    fun findAllByEndDateBefore(date: LocalDate): List<AbsenceEntity>

    fun findAllByStartDateLessThanEqualAndEndDateGreaterThanEqual(
        rangeEnd: LocalDate,
        rangeStart: LocalDate
    ): List<AbsenceEntity>
    fun findAllByIsDeletedFalse(pageable: Pageable): Page<AbsenceEntity>
    fun findByIdAndIsDeletedFalse(id: Long): AbsenceEntity?
    @Query("""
    SELECT a FROM AbsenceEntity a
    WHERE a.isDeleted = false
      AND :date BETWEEN a.startDate AND a.endDate
      AND a.type.name IN :typeNames
    ORDER BY a.startDate ASC, a.id ASC
""")
    fun findActiveByDateAndTypes(
        @Param("date") date: LocalDate,
        @Param("typeNames") typeNames: Set<String>
    ): List<AbsenceEntity>
}
