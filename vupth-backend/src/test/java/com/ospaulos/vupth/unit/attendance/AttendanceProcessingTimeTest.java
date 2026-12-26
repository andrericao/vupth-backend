package com.ospaulos.vupth.unit.attendance;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** deixar-agindo (DEC-539/540): os minutos do atendimento que aplica, age e e revisado. */
class AttendanceProcessingTimeTest {

    private static final OffsetDateTime START = OffsetDateTime.parse("2026-12-25T23:30:00-03:00");

    private static ServiceItem service(int total, Integer application) {
        return service(total, application, null);
    }

    private static ServiceItem service(int total, Integer application, Integer finishing) {
        ServiceItem item = new ServiceItem();
        item.defineTimes(total, application, finishing);
        item.reprice(new BigDecimal("50"), null, null);
        return item;
    }

    private static Attendance created(ServiceItem... items) {
        Attendance a = new Attendance();
        a.setServiceItems(new ArrayList<>(List.of(items)));
        a.onCreate();
        return a;
    }

    private static Attendance started(ServiceItem... items) {
        Attendance a = created(items);
        a.setStartTime(START);
        a.setIsTimerActive(true);
        a.setStatus(AttendanceStatus.IN_PROGRESS);
        return a;
    }

    @Test
    @DisplayName("ocupa so a aplicacao; o comum ocupa o total; misturados somam")
    void occupiedMinutes() {
        assertThat(created(service(60, 15)).getOccupiedMinutes()).isEqualTo(15);
        Attendance common = created(service(30, null));
        assertThat(common.getApplicationMinutes()).isNull();
        assertThat(common.getOccupiedMinutes()).isEqualTo(30);
        Attendance mixed = created(service(60, 15), service(30, null));
        assertThat(mixed.getOccupiedMinutes()).isEqualTo(45);
        assertThat(mixed.getEstimatedTotalMinutes()).isEqualTo(90);
    }

    @Test
    @DisplayName("servico acrescentado na fila soma na ocupacao, nos dois sentidos; so comuns continuam sem aplicacao")
    void addedServices() {
        Attendance common = created(service(30, null));
        common.addServiceItems(List.of(service(20, null)));
        assertThat(common.getApplicationMinutes()).isNull();
        common.addServiceItems(List.of(service(60, 15)));
        assertThat(common.getOccupiedMinutes()).isEqualTo(65);
        assertThat(common.getEstimatedTotalMinutes()).isEqualTo(110);

        Attendance acting = created(service(60, 15));
        acting.addServiceItems(List.of(service(30, null)));
        assertThat(acting.getOccupiedMinutes()).isEqualTo(45);
    }

    @Test
    @DisplayName("a aplicacao fica congelada: mudar o servico depois nao muda o atendimento")
    void frozenAtCreation() {
        ServiceItem item = service(60, 15);
        Attendance a = created(item);
        item.defineTimes(60, 40, 10);
        a.onUpdate();
        assertThat(a.getOccupiedMinutes()).isEqualTo(15);
        assertThat(a.getFinishingMinutes()).isNull();
    }

    @Test
    @DisplayName("tres tempos (DEC-555): aplicacao, agindo e finalizacao somam o total; misturado e acrescentado na fila tambem")
    void threeTimes() {
        Attendance a = created(service(60, 15, 10), service(30, null));
        assertThat(a.getOccupiedMinutes()).isEqualTo(45);
        assertThat(a.getActingMinutes()).isEqualTo(35);
        assertThat(a.getFinishingMinutes()).isEqualTo(10);

        a.addServiceItems(List.of(service(60, 20, 5)));
        assertThat(a.getOccupiedMinutes()).isEqualTo(65);
        assertThat(a.getFinishingMinutes()).isEqualTo(15);
        assertThat(a.getActingMinutes()).isEqualTo(70);

        Attendance common = created(service(30, null));
        assertThat(common.getFinishingMinutes()).isNull();
        assertThat(common.getActingMinutes()).isZero();
    }

    @Test
    @DisplayName("na revisao falta a finalizacao; a segunda demao volta a agir e a finalizacao segue inteira; a pausa nao gasta o tempo")
    void remainingInReviewIsTheFinishing() {
        Attendance a = started(service(60, 15, 10));
        assertThat(a.getRemainingMinutes(START.plusMinutes(5))).isEqualTo(10);
        a.startProcessing(START.plusMinutes(12), 35);

        a.startReview(START.plusMinutes(47)); // segunda demao
        assertThat(a.getRemainingMinutes(START.plusMinutes(47))).isEqualTo(10);
        assertThat(a.getRemainingMinutes(START.plusMinutes(51))).isEqualTo(10);
        a.startProcessing(START.plusMinutes(55), 20);

        a.startFinishing(START.plusMinutes(75));
        assertThat(a.isInReview()).isTrue();
        assertThat(a.getReviewCount()).isEqualTo(1);
        assertThat(a.getRemainingMinutes(START.plusMinutes(75))).isEqualTo(10);
        a.setStatus(AttendanceStatus.PAUSED);
        a.setLastPauseTime(START.plusMinutes(78));
        assertThat(a.getRemainingMinutes(START.plusMinutes(95))).isEqualTo(7);
        assertThat(a.getRemainingMinutes(START.plusHours(3))).isEqualTo(7);
        a.setLastPauseTime(null);
        a.startProcessing(START.plusHours(3), 5); // voltou a agir: a finalizacao recomeca
        assertThat(a.getFinishingStartedAt()).isNull();
    }

    @Test
    @DisplayName("passando da meia-noite: agir nao conta como servico, nem em curso nem depois de duas revisoes")
    void processingIsNotService() {
        Attendance a = started(service(60, 15));

        a.startProcessing(START.plusMinutes(15), 45);
        assertThat(a.getStatus()).isEqualTo(AttendanceStatus.PROCESSING);
        assertThat(a.getProcessingEndsAt()).isEqualTo(START.plusMinutes(60));
        assertThat(a.getServiceDurationInMinutes(START.plusMinutes(50))).isEqualTo(15);
        assertThat(a.isInReview()).isFalse();

        a.startReview(START.plusMinutes(60)); // 00:30 do dia seguinte
        assertThat(a.isInReview()).isTrue();
        assertThat(a.getProcessingStartedAt()).isNull();
        assertThat(a.getProcessingEndsAt()).isNull();
        assertThat(a.getServiceDurationInMinutes(START.plusMinutes(65))).isEqualTo(20);

        a.startProcessing(START.plusMinutes(65), 10);
        a.startReview(START.plusMinutes(80));
        assertThat(a.getReviewCount()).isEqualTo(2);
        assertThat(a.getClosedProcessedMinutes()).isEqualTo(60);

        a.setEndTime(START.plusMinutes(83));
        assertThat(a.getServiceDurationInMinutes()).isEqualTo(23);
    }

    @Test
    @DisplayName("chegar a zero nao muda nada; finalizar sem revisar fecha o tempo agindo")
    void timerIsOnlyAReminder() {
        Attendance a = started(service(60, 15));
        a.startProcessing(START.plusMinutes(15), 45);

        assertThat(a.getServiceDurationInMinutes(START.plusHours(5))).isEqualTo(15);
        assertThat(a.getStatus()).isEqualTo(AttendanceStatus.PROCESSING);

        a.closeProcessing(START.plusMinutes(70));
        a.setEndTime(START.plusMinutes(70));
        assertThat(a.getServiceDurationInMinutes()).isEqualTo(15);
        a.closeProcessing(START.plusMinutes(90)); // repetir nao soma de novo
        assertThat(a.getClosedProcessedMinutes()).isEqualTo(55);
    }

    @Test
    @DisplayName("quem esta agindo pode ser finalizado")
    void processingIsFinishable() {
        assertThat(AttendanceStatus.PROCESSING.isFinishable()).isTrue();
        assertThat(AttendanceStatus.PROCESSING.leftWithoutService()).isFalse();
    }

    @Test
    @DisplayName("DEC-567: a fila diz quantos minutos levou cada etapa feita, somando a segunda demao")
    void spentMinutesOfEachStage() {
        Attendance a = started(service(60, 15, 10));
        var applying = com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse.Processing.of(a);
        assertThat(applying.applicationSpentMinutes()).isNull();
        assertThat(applying.processingSpentMinutes()).isNull();

        a.startProcessing(START.plusMinutes(12), 35);
        var acting = com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse.Processing.of(a);
        assertThat(acting.applicationSpentMinutes()).isEqualTo(12);
        assertThat(acting.processingSpentMinutes()).isNull();

        a.startReview(START.plusMinutes(42)); // segunda demao: a etapa 1 volta a ser a atual
        var second = com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse.Processing.of(a);
        assertThat(second.applicationSpentMinutes()).isNull();
        a.startProcessing(START.plusMinutes(50), 10);
        assertThat(com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse.Processing.of(a)
                .applicationSpentMinutes()).isEqualTo(20);

        a.startFinishing(START.plusMinutes(61));
        var finishing = com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse.Processing.of(a);
        assertThat(finishing.applicationSpentMinutes()).isEqualTo(20);
        assertThat(finishing.processingSpentMinutes()).isEqualTo(41); // 30 e 11
    }
}
