package com.b.beep.domain.attendance.error

import com.b.beep.global.exception.CustomError
import org.springframework.http.HttpStatus

enum class AttendanceError(override val status: HttpStatus, override val message: String) : CustomError {
    ATTENDANCE_NOT_FOUND(HttpStatus.NOT_FOUND, "출석 기록을 찾을 수 없습니다."),
    ALREADY_ATTENDED(HttpStatus.BAD_REQUEST, "이미 출석처리 되었습니다."),
    ROOM_MISMATCH(HttpStatus.BAD_REQUEST, "출석하려는 실과 등록된 스케줄이 다릅니다."),
    ROOM_PLACEMENT_CHANGED(HttpStatus.CONFLICT, "선택한 학생이 이 실에 배치되어 있지 않습니다. 출석 현황을 새로고침해 주세요."),
    TYPE_MISMATCH(HttpStatus.BAD_REQUEST, "출석하려는 타입과 등록된 스케줄이 다릅니다."),
    NOT_EXISTS_ATTEND_TYPE(HttpStatus.NOT_FOUND, "출석하려는 타입이 등록되지 않았습니다."),
    SCHEDULE_NOT_FOUND(HttpStatus.NOT_FOUND, "해당 교시에 스케줄이 등록되지 않았습니다."),
    TIME_UNAVAILABLE(HttpStatus.BAD_REQUEST, "출석할 수 없는 시간입니다."),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT, "동시 요청으로 인해 처리할 수 없습니다. 다시 시도해주세요."),
    FUTURE_DATE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "미래 날짜의 출석 기록은 조회할 수 없습니다."),
    HELPER_NOT_ATTENDED(HttpStatus.BAD_REQUEST, "출석을 완료한 후에 도움을 줄 수 있습니다."),
    INVALID_HELP_QR(HttpStatus.BAD_REQUEST, "유효하지 않거나 만료된 QR입니다."),
}
