package com.ospaulos.vupth.domain.attendance.processing;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.professional.model.Professional;

import java.util.UUID;

/** deixar-agindo (DEC-539): as duas regras da revisao que valem tambem para iniciar, pausar, retomar, finalizar e retirar. */
public final class ReviewCycle {

    private ReviewCycle() {
    }

    /** Uma revisao por vez, e nada comeca, pausa ou volta enquanto ela esta aberta. */
    public static void assertNoReview(Professional professional) {
        professional.getCurrentAttendance().filter(Attendance::isInReview).ifPresent(reviewed -> {
            throw ProcessingException.reviewInProgress(reviewed);
        });
    }

    /** A revisao acabou (deixou agir de novo, finalizou ou saiu): quem ela pausou volta sozinho. */
    public static void release(AttendanceRepository attendances, UUID reviewedId) {
        for (Attendance paused : attendances.findPausedByReviewOf(reviewedId)) {
            paused.resumeTimer();
            paused.setPausedByReviewOf(null);
            attendances.save(paused);
        }
    }
}
