package com.ospaulos.vupth.domain.attendance.estimate;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AttendanceEstimateRepository extends JpaRepository<AttendanceEstimate, UUID> {

    List<AttendanceEstimate> findByAttendanceIdOrderByRecordedAtAsc(UUID attendanceId);
}
