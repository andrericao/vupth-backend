package com.ospaulos.vupth.unit.queue;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.professional.model.ProfessionalInterval;
import com.ospaulos.vupth.domain.queue.service.QueueUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ospaulos.vupth.domain.shared.BusinessClock;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests — QueueUtils.calculateWaitingTimeForPosition (spec item #11d).
 *
 * Funcao pura: queue de atendimentos + intervalos do profissional + agora + posicao.
 * Cobre intervalos recorrentes previstos (projecao em hoje, desloca pra frente,
 * some na proxima), iniciados hoje (day-scoped), unexpected, e null-safety.
 */
class QueueUtilsTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-06-16");

    /**
     * Instantes deste teste sao escritos como RELOGIO DA LOJA (BUG2b): o {@code fixedStartTime} da
     * refeicao e hora de parede no fuso de negocio, entao "agora" tem de estar no mesmo relogio para
     * as relacoes do cenario (11:00 antes do almoco de 12:00) valerem.
     */
    private static OffsetDateTime at(String isoDate, String wallTime) {
        return BusinessClock.at(LocalDate.parse(isoDate), LocalTime.parse(wallTime));
    }

    private static final OffsetDateTime NOW = at("2026-06-16", "11:00");

    // ── helpers ──────────────────────────────────────────────────

    private Attendance att(int minutes) {
        Attendance a = mock(Attendance.class);
        when(a.getOccupiedMinutes()).thenReturn(minutes);
        return a;
    }

    /** deixar-agindo (DEC-555): aplicacao, agindo e finalizacao. */
    private Attendance att(int application, int acting, int finishing) {
        Attendance a = att(application);
        when(a.getActingMinutes()).thenReturn(acting);
        when(a.getFinishingTotalMinutes()).thenReturn(finishing);
        return a;
    }

    /** Alguem em aberto que ainda nao foi revisado. */
    private Attendance open(com.ospaulos.vupth.domain.attendance.AttendanceStatus status, int remaining, int acting, int finishing) {
        Attendance a = att(15, acting, finishing);
        when(a.getStatus()).thenReturn(status);
        when(a.getServiceMinutesBeforeReview()).thenReturn(null);
        when(a.getRemainingMinutes(NOW)).thenReturn(remaining);
        return a;
    }

    /** A mesma espera pelas tres contas: a da tela da loja, a do cliente e a que grava o horario previsto. */
    private void assertWait(int expected, List<Attendance> queue, Attendance current, List<Attendance> beside) {
        assertThat(QueueUtils.professionalEta(queue, List.of(), current, beside, NOW)).isEqualTo(expected);
        int busy = QueueUtils.busyMinutes(current, beside, NOW);
        OffsetDateTime freeAt = NOW.plusMinutes(busy);
        assertThat(QueueUtils.lockedClientWait(queue, busy, List.of(), List.of(), NOW,
                com.ospaulos.vupth.domain.queue.service.FinishingTimeline.of(current, beside, freeAt))).isEqualTo(expected);
        assertThat(com.ospaulos.vupth.domain.queue.service.FinishingTimeline.of(current, beside, freeAt)
                .afterServing(queue, freeAt)).isEqualTo(NOW.plusMinutes(expected));
    }

    @Test
    @DisplayName("finalizacao de quem espera (DEC-555): so ocupa depois do tempo agindo, e antes do proximo cliente")
    void finishing_ofWhoIsWaiting() {
        Attendance painting = att(15, 35, 10);
        assertWait(15, List.of(painting), null, List.of()); // so ela: o proximo entra enquanto age
        assertWait(45, List.of(painting, att(30)), null, List.of()); // 11:45, antes das 11:50
        assertWait(70 + 15, List.of(painting, att(30), att(30)), null, List.of()); // venceu as 11:50: vem depois do segundo corte
        assertWait(30, List.of(att(15, 0, 10), att(5)), null, List.of()); // sem tempo agindo, emenda
    }

    @Test
    @DisplayName("finalizacao de quem ja esta em aberto: agindo, em aplicacao e com o tempo vencido")
    void finishing_ofWhoIsOpen() {
        var processing = com.ospaulos.vupth.domain.attendance.AttendanceStatus.PROCESSING;
        var inProgress = com.ospaulos.vupth.domain.attendance.AttendanceStatus.IN_PROGRESS;
        Attendance acting = open(processing, 0, 35, 10);

        when(acting.getProcessingEndsAt()).thenReturn(NOW.plusMinutes(20));
        assertWait(0, List.of(), null, List.of(acting));
        assertWait(40, List.of(att(30)), null, List.of(acting));
        when(acting.getProcessingEndsAt()).thenReturn(NOW.minusMinutes(5)); // chegou a zero: e a primeira coisa a fazer
        assertWait(10, List.of(), null, List.of(acting));
        assertWait(40, List.of(att(30)), null, List.of(acting));

        when(acting.getProcessingEndsAt()).thenReturn(NOW.plusMinutes(20));
        Attendance haircut = open(inProgress, 25, 0, 0); // termina depois que o outro acabou de agir
        assertWait(35, List.of(), haircut, List.of(haircut, acting));

        Attendance applying = open(inProgress, 5, 35, 10); // livre em 5, finaliza a partir de 40
        assertWait(35, List.of(att(30)), applying, List.of(applying));
        assertWait(75, List.of(att(30), att(30)), applying, List.of(applying));
    }

    @Test
    @DisplayName("na revisao a finalizacao e o que resta do proprio atendimento: nao conta duas vezes")
    void finishing_inReviewIsNotCountedTwice() {
        Attendance reviewed = open(com.ospaulos.vupth.domain.attendance.AttendanceStatus.IN_PROGRESS, 10, 35, 10);
        when(reviewed.getId()).thenReturn(java.util.UUID.randomUUID());
        when(reviewed.isInReview()).thenReturn(true);
        when(reviewed.getServiceMinutesBeforeReview()).thenReturn(15);
        assertWait(100, List.of(att(30), att(30), att(30)), reviewed, List.of(reviewed));
    }

    @Test
    @DisplayName("finalizacao e almoco no mesmo intervalo: os dois ocupam, um depois do outro")
    void finishing_andMeal() {
        // 11:00 aplica, 11:15 corte de 60 ate 12:15; venceram a finalizacao (11:50) e o almoco (12:00)
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(att(15, 35, 10), att(60)),
                List.of(recurring("12:00", 60)), NOW, 2)).isEqualTo(145);
    }

    @Test
    @DisplayName("agenda com finalizacao (DEC-555): anda ate nem a aplicacao nem a finalizacao cruzarem um reservado")
    void agendaSlot_withFinishing() {
        var mine = new com.ospaulos.vupth.domain.queue.service.HandsOn(15, 35, 10); // ocupa 0-15 e 50-60
        OffsetDateTime eleven = at("2026-06-16", "11:00");
        var haircut = new QueueUtils.AgendaSlot(at("2026-06-16", "11:45"), 30); // 11:45-12:15
        assertThat(mine.at(eleven)).containsExactly(new QueueUtils.AgendaSlot(eleven, 15),
                new QueueUtils.AgendaSlot(eleven.plusMinutes(50), 10));
        assertThat(QueueUtils.assignAgendaSlot(eleven, mine, List.of())).isEqualTo(eleven);
        // a finalizacao (11:50) cruza: com o inicio as 11:25 ela encosta no fim do corte
        assertThat(QueueUtils.assignAgendaSlot(eleven, mine, List.of(haircut))).isEqualTo(eleven.plusMinutes(25));
        assertThat(QueueUtils.firstFree(eleven, eleven.plusMinutes(10), mine, List.of(haircut), t -> true)).isEmpty();
        assertThat(QueueUtils.firstFree(eleven, eleven.plusMinutes(25), mine, List.of(haircut), t -> true))
                .contains(eleven.plusMinutes(25));
        // sem finalizacao, a conta de sempre
        assertThat(QueueUtils.assignAgendaSlot(at("2026-06-16", "11:30"),
                com.ospaulos.vupth.domain.queue.service.HandsOn.common(30), List.of(haircut))).isEqualTo(at("2026-06-16", "12:15"));
    }

    /** Recorrente previsto (nao iniciado): startTime null, usa fixedStartTime. */
    private ProfessionalInterval recurring(String time, int dur) {
        return ProfessionalInterval.createRecurring(null, dur, LocalTime.parse(time), "WEEKDAYS", "meal");
    }

    private ProfessionalInterval startedAt(OffsetDateTime actualStart, int dur) {
        ProfessionalInterval iv = recurring("12:00", dur);
        iv.setActualStartTime(actualStart);
        iv.setIsActive(true);
        iv.setPlannedEndTime(actualStart.plusMinutes(dur));
        return iv;
    }

    private ProfessionalInterval unexpected(OffsetDateTime start, int dur) {
        return ProfessionalInterval.createUnexpected(null, dur, start, "break");
    }

    /** Refeicao recorrente iniciada e ENCERRADA hoje (ja consumida). */
    private ProfessionalInterval doneToday(OffsetDateTime start, OffsetDateTime end) {
        ProfessionalInterval iv = recurring("12:00", 60);
        iv.setActualStartTime(start);
        iv.setActualEndTime(end);
        iv.setIsActive(false);
        return iv;
    }

    // ── testes ───────────────────────────────────────────────────

    @Test
    @DisplayName("sem intervalos: espera = soma das duracoes a frente")
    void noIntervals_sumsDurations() {
        var queue = List.of(att(30), att(30), att(30));
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, List.of(), NOW, 3)).isEqualTo(90);
    }

    @Test
    @DisplayName("posicao 0 e fila vazia retornam 0")
    void zeroPositionOrEmpty() {
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(att(30)), List.of(), NOW, 0)).isZero();
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(), List.of(), NOW, 0)).isZero();
    }

    @Test
    @DisplayName("recorrente null-safe: nao lanca NPE (usa fixedStartTime, nao startTime)")
    void recurring_nullStartTime_doesNotThrow() {
        var queue = List.of(att(30), att(30), att(30));
        var intervals = List.of(recurring("12:00", 60));
        assertThatCode(() -> QueueUtils.calculateWaitingTimeForPosition(queue, intervals, NOW, 3))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("previsto dentro da janela: soma a duracao da refeicao (cliente atendido apos 12:00)")
    void previsto_withinWindow_counts() {
        var queue = List.of(att(30), att(30), att(30)); // 11:00→11:30→12:00→12:30
        var intervals = List.of(recurring("12:00", 60));
        // pos 3: atendimentos cruzam 12:00 → almoco (60) entra
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, intervals, NOW, 3)).isEqualTo(150);
    }

    @Test
    @DisplayName("refeicao pulada hoje (Nao almocar — item #41) nao conta no ETA")
    void skippedToday_notCounted() {
        var queue = List.of(att(30), att(30), att(30)); // mesmo cenario do previsto_withinWindow (150)
        var meal = recurring("12:00", 60);
        meal.skipOn(TODAY); // dia do NOW
        // sem o almoco (pulado), so as 3 duracoes contam
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, List.of(meal), NOW, 3)).isEqualTo(90);
    }

    @Test
    @DisplayName("skip de OUTRO dia nao afeta o ETA de hoje (skip e day-scoped)")
    void skippedAnotherDay_stillCounts() {
        var queue = List.of(att(30), att(30), att(30));
        var meal = recurring("12:00", 60);
        meal.skipOn(TODAY.minusDays(1)); // ontem
        // pulou ontem, hoje a refeicao volta a contar → 150
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, List.of(meal), NOW, 3)).isEqualTo(150);
    }

    @Test
    @DisplayName("previsto nao alcancado: cliente atendido antes do horario → refeicao nao conta")
    void previsto_servedBeforeMeal_notCounted() {
        var queue = List.of(att(30)); // servido 11:30, antes do almoco 12:00
        var intervals = List.of(recurring("12:00", 60));
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, intervals, NOW, 1)).isEqualTo(30);
    }

    @Test
    @DisplayName("some na proxima: agora 18:30, almoco (12:00) ja passou da janta (18:00) → some; so a janta conta")
    void previsto_disappearsAtNextMeal() {
        OffsetDateTime now = at("2026-06-16", "18:30");
        var queue = List.of(att(30));
        var intervals = List.of(recurring("12:00", 60), recurring("18:00", 60));
        // almoco some (projetado 18:30 >= janta 18:00); janta (60) conta
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, intervals, now, 1)).isEqualTo(90);
    }

    @Test
    @DisplayName("iniciado hoje (em pausa agora): conta so o tempo restante da refeicao")
    void startedToday_countsRemaining() {
        OffsetDateTime now = at("2026-06-16", "12:30");
        // iniciou 12:00, 60min → termina 13:00 → restam 30
        var intervals = List.of(startedAt(at("2026-06-16", "12:00"), 60));
        var queue = List.of(att(30));
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, intervals, now, 1)).isEqualTo(60);
    }

    @Test
    @DisplayName("posicao 0 com refeicao EM CURSO: espera o restante dela, nao 'agora' (fila vazia ou nao)")
    void startedToday_positionZero_countsRemaining() {
        OffsetDateTime now = at("2026-06-16", "12:30");
        // iniciou 12:00, 60min → restam 30. Ninguem a frente, mas o profissional esta almocando.
        var intervals = List.of(startedAt(at("2026-06-16", "12:00"), 60));
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(), intervals, now, 0)).isEqualTo(30);
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(att(30)), intervals, now, 0)).isEqualTo(30);
    }

    @Test
    @DisplayName("posicao 0 com pausa avulsa EM CURSO: espera o restante dela")
    void unexpectedInProgress_positionZero_countsRemaining() {
        // pausa 10:50/20min → termina 11:10; NOW 11:00 → restam 10
        var intervals = List.of(unexpected(at("2026-06-16", "10:50"), 20));
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(), intervals, NOW, 0)).isEqualTo(10);
    }

    @Test
    @DisplayName("posicao 0: refeicao PREVISTA ja vencida e nao iniciada nao conta — so o que esta acontecendo")
    void previstoOverdue_positionZero_notCounted() {
        OffsetDateTime now = at("2026-06-16", "12:30");
        // almoco previsto 12:00, nao iniciado: o profissional esta trabalhando, a loja so projeta
        var intervals = List.of(recurring("12:00", 60));
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(), intervals, now, 0)).isZero();
    }

    @Test
    @DisplayName("professionalEta com fila vazia e refeicao em curso: o snapshot da loja mostra o restante")
    void professionalEta_emptyQueue_mealInProgress() {
        OffsetDateTime now = at("2026-06-16", "12:30");
        var intervals = List.of(startedAt(at("2026-06-16", "12:00"), 60));
        assertThat(QueueUtils.professionalEta(List.of(), intervals, null, now)).isEqualTo(30);
    }

    @Test
    @DisplayName("busyMinutes: na revisao soma so quem ela pausou; fora dela, so o corrente")
    void busyMinutes_countsWhoTheReviewPaused() {
        var id = java.util.UUID.randomUUID();
        Attendance reviewed = mock(Attendance.class);
        when(reviewed.getId()).thenReturn(id);
        when(reviewed.isInReview()).thenReturn(true);
        when(reviewed.getRemainingMinutes(NOW)).thenReturn(5);
        Attendance byReview = mock(Attendance.class);
        when(byReview.getStatus()).thenReturn(com.ospaulos.vupth.domain.attendance.AttendanceStatus.PAUSED);
        when(byReview.getPausedByReviewOf()).thenReturn(id);
        when(byReview.getRemainingMinutes(NOW)).thenReturn(20);
        Attendance byHand = mock(Attendance.class);
        when(byHand.getStatus()).thenReturn(com.ospaulos.vupth.domain.attendance.AttendanceStatus.PAUSED);
        when(byHand.getRemainingMinutes(NOW)).thenReturn(40);
        var beside = List.of(reviewed, byReview, byHand);

        assertThat(QueueUtils.busyMinutes(reviewed, beside, NOW)).isEqualTo(25);
        when(reviewed.isInReview()).thenReturn(false);
        assertThat(QueueUtils.busyMinutes(reviewed, beside, NOW)).isEqualTo(5);
        assertThat(QueueUtils.busyMinutes(null, beside, NOW)).isZero();
    }

    @Test
    @DisplayName("day-scoped: intervalo iniciado ONTEM nao carrega (tratado como previsto hoje)")
    void startedYesterday_noCarryover() {
        // actualStartTime ontem, isActive=true, fixedStartTime 12:00 → hoje vira previsto
        var stale = startedAt(at("2026-06-15", "12:00"), 60);
        var queue = List.of(att(30)); // servido 11:30 < 12:00 → previsto nao conta
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, List.of(stale), NOW, 1)).isEqualTo(30);
    }

    @Test
    @DisplayName("refeicao ja feita hoje (encerrada) nao reaparece como previsto")
    void doneToday_notRecounted() {
        OffsetDateTime now = at("2026-06-16", "13:00");
        // almoco iniciado 12:00 e encerrado 12:45 hoje
        var done = doneToday(at("2026-06-16", "12:00"),
                at("2026-06-16", "12:45"));
        var queue = List.of(att(30));
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, List.of(done), now, 1)).isEqualTo(30);
    }

    @Test
    @DisplayName("unexpected agendado durante o atendimento: empurrado para depois e somado")
    void unexpected_pushedAndCounted() {
        // pausa avulsa 11:15/20min, atendimento 30min comeca 11:00
        var intervals = List.of(unexpected(at("2026-06-16", "11:15"), 20));
        var queue = List.of(att(30), att(30));
        // i=0: att 11:00→11:30 (pausa 11:15 empurrada p/ 11:30); i=1 drena pausa(20)+att(30)
        // total = 30 + 20 + 30 = 80
        assertThat(QueueUtils.calculateWaitingTimeForPosition(queue, intervals, NOW, 2)).isEqualTo(80);
    }

    // ── lock da refeicao no ingresso (item #37) ──────────────────

    /** Recorrente previsto com id (necessario para o lock identificar a refeicao). */
    private ProfessionalInterval recurringWithId(String time, int dur, java.util.UUID id) {
        ProfessionalInterval iv = recurring(time, dur);
        iv.setId(id);
        return iv;
    }

    @Test
    @DisplayName("mealsCountedForPosition: refeicao prevista dentro da janela e travada (retorna id)")
    void mealsCounted_withinWindow_returnsId() {
        var id = java.util.UUID.randomUUID();
        var queue = List.of(att(30), att(30), att(30)); // cruzam 12:00
        var intervals = List.of(recurringWithId("12:00", 60, id));
        assertThat(QueueUtils.mealsCountedForPosition(queue, intervals, NOW, 3)).containsExactly(id);
    }

    @Test
    @DisplayName("mealsCountedForPosition: refeicao nao alcancada nao e travada (set vazio)")
    void mealsCounted_notReached_empty() {
        var id = java.util.UUID.randomUUID();
        var queue = List.of(att(30)); // servido 11:30 < almoco 12:00
        var intervals = List.of(recurringWithId("12:00", 60, id));
        assertThat(QueueUtils.mealsCountedForPosition(queue, intervals, NOW, 1)).isEmpty();
    }

    @Test
    @DisplayName("mealsCountedForPosition: refeicao EM CURSO e travada para o primeiro da fila (pos 0)")
    void mealsCounted_startedMeal_positionZero_returnsId() {
        var id = java.util.UUID.randomUUID();
        var meal = startedAt(at("2026-06-16", "12:00"), 60);
        meal.setId(id);
        var now = at("2026-06-16", "12:30");
        assertThat(QueueUtils.mealsCountedForPosition(List.of(att(30)), List.of(meal), now, 0)).containsExactly(id);
    }

    @Test
    @DisplayName("mealsCountedForPosition: refeicao EM CURSO tambem e travada para quem entra atras de alguem")
    void mealsCounted_startedMeal_behindQueue_returnsId() {
        var id = java.util.UUID.randomUUID();
        var meal = startedAt(at("2026-06-16", "12:00"), 60);
        meal.setId(id);
        var now = at("2026-06-16", "12:30");
        assertThat(QueueUtils.mealsCountedForPosition(List.of(att(30), att(30)), List.of(meal), now, 1))
                .containsExactly(id);
    }

    @Test
    @DisplayName("mealsCountedForPosition: posicao 0 nao trava refeicao PREVISTA (a fila nao a alcanca)")
    void mealsCounted_positionZero_empty() {
        var intervals = List.of(recurringWithId("12:00", 60, java.util.UUID.randomUUID()));
        assertThat(QueueUtils.mealsCountedForPosition(List.of(att(30)), intervals, NOW, 0)).isEmpty();
    }

    @Test
    @DisplayName("lockedClientWait: restante do atual + atendimentos a frente + duracao cheia da refeicao travada")
    void lockedWait_prevista_fullDuration() {
        var ahead = List.of(att(30), att(30));
        var locked = List.of(recurring("12:00", 60)); // prevista hoje
        // 10 (atual) + 60 (a frente) + 60 (refeicao travada) = 130
        assertThat(QueueUtils.lockedClientWait(ahead, 10, locked, TODAY))
                .isEqualTo(130);
    }

    @Test
    @DisplayName("lockedClientWait: refeicao travada porem pulada no dia (#41) contribui 0")
    void lockedWait_skipped_contributesZero() {
        var ahead = List.of(att(30), att(30));
        var meal = recurring("12:00", 60);
        meal.skipOn(TODAY);
        // 0 + 60 + 0 (refeicao pulada cai mesmo travada) = 60
        assertThat(QueueUtils.lockedClientWait(ahead, 0, List.of(meal), TODAY))
                .isEqualTo(60);
    }

    @Test
    @DisplayName("lockedClientWait: refeicao travada porem ja encerrada hoje contribui 0")
    void lockedWait_doneToday_contributesZero() {
        var ahead = List.of(att(30));
        var done = doneToday(at("2026-06-16", "12:00"),
                at("2026-06-16", "12:45"));
        // 0 + 30 + 0 (ja consumida) = 30
        assertThat(QueueUtils.lockedClientWait(ahead, 0, List.of(done), TODAY))
                .isEqualTo(30);
    }

    @Test
    @DisplayName("lockedClientWait: null-safe (sem refeicoes travadas e sem atendimentos a frente)")
    void lockedWait_nullSafe() {
        assertThat(QueueUtils.lockedClientWait(null, 15, null, TODAY))
                .isEqualTo(15);
        assertThat(QueueUtils.lockedClientWait(List.of(), -5, List.of(), TODAY))
                .isZero(); // currentRemaining negativo e tratado como 0
    }

    // ── Encaixe / ramp (item #38) ────────────────────────────────

    /** Atendimento encaixado (isFit): contribui rampado. D=minutes, length inicial=aheadLength. */
    private Attendance fitAtt(int minutes, int aheadLength) {
        Attendance a = mock(Attendance.class);
        when(a.getOccupiedMinutes()).thenReturn(minutes);
        when(a.isFit()).thenReturn(true);
        when(a.getFitAheadLength()).thenReturn(aheadLength);
        return a;
    }

    @Test
    @DisplayName("effective: atendimento NORMAL contribui sempre o tempo cheio (sem ramp)")
    void effective_normal_full() {
        var normal = att(30);
        assertThat(QueueUtils.effectiveEstimatedMinutes(normal, 0)).isEqualTo(30);
        assertThat(QueueUtils.effectiveEstimatedMinutes(normal, 9)).isEqualTo(30);
    }

    @Test
    @DisplayName("effective: encaixe no instante (index == length) contribui 0 — ninguem sente")
    void effective_fit_atInsertion_zero() {
        // D=40, length=5, recem-encaixado -> 5 clientes ainda a frente -> 0 cotas maduras
        assertThat(QueueUtils.effectiveEstimatedMinutes(fitAtt(40, 5), 5)).isZero();
    }

    @Test
    @DisplayName("effective: ramp linear sobe uma fatia (D/length) a cada cliente que sai da frente")
    void effective_fit_rampSteps() {
        // D=40, length=5 -> fatia = 8 min. index = clientes a frente agora.
        Attendance fit = fitAtt(40, 5);
        assertThat(QueueUtils.effectiveEstimatedMinutes(fit, 5)).isEqualTo(0);   // 0 cotas
        assertThat(QueueUtils.effectiveEstimatedMinutes(fit, 4)).isEqualTo(8);   // 1 cota
        assertThat(QueueUtils.effectiveEstimatedMinutes(fit, 3)).isEqualTo(16);  // 2 cotas
        assertThat(QueueUtils.effectiveEstimatedMinutes(fit, 2)).isEqualTo(24);  // 3 cotas
        assertThat(QueueUtils.effectiveEstimatedMinutes(fit, 1)).isEqualTo(32);  // 4 cotas
        assertThat(QueueUtils.effectiveEstimatedMinutes(fit, 0)).isEqualTo(40);  // boca da fila = D cheio
    }

    @Test
    @DisplayName("effective: na boca da fila (index 0) e alem do length o encaixe contribui o D cheio")
    void effective_fit_atFrontFull() {
        assertThat(QueueUtils.effectiveEstimatedMinutes(fitAtt(40, 5), 0)).isEqualTo(40);
        // index negativo (clamp) tambem -> cheio
        assertThat(QueueUtils.effectiveEstimatedMinutes(fitAtt(40, 5), -1)).isEqualTo(40);
    }

    @Test
    @DisplayName("effective: encaixe sem ninguem a frente (length 0) contribui cheio desde o inicio")
    void effective_fit_zeroLength_full() {
        assertThat(QueueUtils.effectiveEstimatedMinutes(fitAtt(40, 0), 0)).isEqualTo(40);
    }

    @Test
    @DisplayName("effective: null-safe (atendimento nulo -> 0)")
    void effective_nullSafe() {
        assertThat(QueueUtils.effectiveEstimatedMinutes(null, 0)).isZero();
    }

    @Test
    @DisplayName("lockedClientWait: encaixe a frente entra rampado conforme a posicao dele na fila")
    void lockedWait_withFit_ramped() {
        // fila a frente do cliente: [normal 30, encaixe(D=40,len=5) na posicao 1]
        // o encaixe esta no index 1 -> 4 cotas maduras de fatia 8 -> contribui 32
        var ahead = List.of(att(30), fitAtt(40, 5));
        // 0 (atual) + 30 (normal) + 32 (encaixe rampado) = 62
        assertThat(QueueUtils.lockedClientWait(ahead, 0, List.of(), TODAY))
                .isEqualTo(62);
    }

    // ── Item 40 — intencao de fila com horario-alvo (funcoes puras) ─────────────────

    private static final OffsetDateTime TARGET = at("2026-06-16", "17:00");

    @Test
    @DisplayName("isTargetFeasible: ETA atual mais cedo que o alvo -> viavel")
    void targetFeasible_etaBeforeTarget() {
        // agora 11:00 + 120min = 13:00 < 17:00 -> ha margem para segurar a intencao
        assertThat(QueueUtils.isTargetFeasible(NOW, 120, TARGET)).isTrue();
    }

    @Test
    @DisplayName("isTargetFeasible: fila ja preve atender em cima/depois do alvo -> recusa")
    void targetFeasible_etaAtOrAfterTarget() {
        // 11:00 + 360min = 17:00 (em cima) -> recusa
        assertThat(QueueUtils.isTargetFeasible(NOW, 360, TARGET)).isFalse();
        // 11:00 + 420min = 18:00 (depois) -> recusa
        assertThat(QueueUtils.isTargetFeasible(NOW, 420, TARGET)).isFalse();
    }

    @Test
    @DisplayName("isTargetFeasible: null-safe")
    void targetFeasible_nullSafe() {
        assertThat(QueueUtils.isTargetFeasible(null, 60, TARGET)).isFalse();
        assertThat(QueueUtils.isTargetFeasible(NOW, 60, null)).isFalse();
    }

    @Test
    @DisplayName("shouldConfirmIntent: previsto ainda antes do alvo -> nao confirma (segue cedendo)")
    void confirmIntent_stillBefore() {
        assertThat(QueueUtils.shouldConfirmIntent(NOW, 120, TARGET, 0)).isFalse();
    }

    @Test
    @DisplayName("shouldConfirmIntent: previsto cruzou o alvo -> confirma")
    void confirmIntent_crossed() {
        // 11:00 + 360 = 17:00 >= 17:00 -> confirma
        assertThat(QueueUtils.shouldConfirmIntent(NOW, 360, TARGET, 0)).isTrue();
        // 11:00 + 380 = 17:20 > 17:00 -> confirma
        assertThat(QueueUtils.shouldConfirmIntent(NOW, 380, TARGET, 0)).isTrue();
    }

    @Test
    @DisplayName("shouldConfirmIntent: tolerancia confirma quando 'encosta' antes do alvo")
    void confirmIntent_tolerance() {
        // 11:00 + 345 = 16:45; alvo - 15min = 16:45 -> encosta, confirma
        assertThat(QueueUtils.shouldConfirmIntent(NOW, 345, TARGET, 15)).isTrue();
        // 11:00 + 344 = 16:44 < 16:45 -> ainda nao
        assertThat(QueueUtils.shouldConfirmIntent(NOW, 344, TARGET, 15)).isFalse();
    }

    @Test
    @DisplayName("assignAgendaSlot: sem reservas -> pega o proprio alvo")
    void assignSlot_empty() {
        assertThat(QueueUtils.assignAgendaSlot(TARGET, 30, List.of())).isEqualTo(TARGET);
    }

    @Test
    @DisplayName("assignAgendaSlot: colisao no mesmo alvo -> proximo recebe alvo + duracao")
    void assignSlot_collision_chained() {
        var reserved = List.of(new QueueUtils.AgendaSlot(TARGET, 30)); // 17:00-17:30 ocupado
        // 2o pedido para 17:00, 30min -> 17:30
        assertThat(QueueUtils.assignAgendaSlot(TARGET, 30, reserved))
                .isEqualTo(at("2026-06-16", "17:30"));
    }

    @Test
    @DisplayName("assignAgendaSlot: cadeia de colisoes empurra ate o primeiro buraco livre")
    void assignSlot_chainOfCollisions() {
        var reserved = List.of(
                new QueueUtils.AgendaSlot(TARGET, 30),                                       // 17:00-17:30
                new QueueUtils.AgendaSlot(at("2026-06-16", "17:30"), 30)  // 17:30-18:00
        );
        assertThat(QueueUtils.assignAgendaSlot(TARGET, 30, reserved))
                .isEqualTo(at("2026-06-16", "18:00"));
    }

    @Test
    @DisplayName("assignAgendaSlot: alvo nao colide -> mantem o alvo mesmo com reservas adiante")
    void assignSlot_noOverlap_keepsTarget() {
        var reserved = List.of(
                new QueueUtils.AgendaSlot(at("2026-06-16", "18:00"), 30) // 18:00-18:30
        );
        // alvo 17:00 + 30 = 17:30, nao toca 18:00 -> mantem 17:00
        assertThat(QueueUtils.assignAgendaSlot(TARGET, 30, reserved)).isEqualTo(TARGET);
    }

    // ── horario-alvo empurrado para depois da refeicao (Client 03/07) ──

    @Test
    @DisplayName("pushPastBreaks: alvo 12:30 com almoco 12:00-13:00 -> 13:00")
    void pushPastBreaks_insideMeal() {
        var meal = recurring("12:00", 60);
        assertThat(QueueUtils.pushPastBreaks(at("2026-06-16", "12:30"), 30, List.of(meal)))
                .isEqualTo(at("2026-06-16", "13:00"));
    }

    @Test
    @DisplayName("pushPastBreaks: servico que comeca antes mas invade o almoco tambem vai para depois")
    void pushPastBreaks_overlapsStart() {
        var meal = recurring("12:00", 60);
        assertThat(QueueUtils.pushPastBreaks(at("2026-06-16", "11:45"), 30, List.of(meal)))
                .isEqualTo(at("2026-06-16", "13:00"));
    }

    @Test
    @DisplayName("pushPastBreaks: cabe antes do almoco -> nao mexe")
    void pushPastBreaks_fitsBefore() {
        var meal = recurring("12:00", 60);
        assertThat(QueueUtils.pushPastBreaks(at("2026-06-16", "11:00"), 30, List.of(meal)))
                .isEqualTo(at("2026-06-16", "11:00"));
    }

    @Test
    @DisplayName("pushPastBreaks: almoco pulado no dia (#41) nao empurra")
    void pushPastBreaks_skippedMeal() {
        var meal = recurring("12:00", 60);
        meal.skipOn(TODAY);
        assertThat(QueueUtils.pushPastBreaks(at("2026-06-16", "12:30"), 30, List.of(meal)))
                .isEqualTo(at("2026-06-16", "12:30"));
    }

    @Test
    @DisplayName("pushPastBreaks: encadeia — sair do almoco e cair numa pausa avulsa empurra de novo")
    void pushPastBreaks_chained() {
        var meal = recurring("12:00", 60);
        var pause = unexpected(at("2026-06-16", "13:00"), 20);
        assertThat(QueueUtils.pushPastBreaks(at("2026-06-16", "12:30"), 30, List.of(meal, pause)))
                .isEqualTo(at("2026-06-16", "13:20"));
    }

    // ── refeicoes como blocos da agenda publica (agenda-publica-com-expediente) ──

    @Test
    @DisplayName("breakSlots: almoco recorrente vira um bloco por dia, fora o dia pulado e o que ja passou")
    void breakSlots_onePerDayExceptSkippedAndPast() {
        var meal = recurring("12:00", 60);
        meal.skipOn(LocalDate.parse("2026-06-17"));

        var slots = QueueUtils.breakSlots(List.of(meal), LocalDate.parse("2026-06-16"),
                LocalDate.parse("2026-06-19"), at("2026-06-16", "14:00"));

        // 16/06 ja passou (14:00 > 13:00), 17/06 pulado: sobram 18 e 19.
        assertThat(slots).containsExactly(
                new QueueUtils.AgendaSlot(at("2026-06-18", "12:00"), 60),
                new QueueUtils.AgendaSlot(at("2026-06-19", "12:00"), 60));
    }

    @Test
    @DisplayName("breakSlots: pausa avulsa aparece uma vez so, mesmo cobrindo varios dias do intervalo")
    void breakSlots_unexpectedOnce() {
        var pause = unexpected(at("2026-06-16", "15:00"), 20);

        var slots = QueueUtils.breakSlots(List.of(pause), LocalDate.parse("2026-06-16"),
                LocalDate.parse("2026-06-18"), at("2026-06-16", "08:00"));

        assertThat(slots).containsExactly(new QueueUtils.AgendaSlot(at("2026-06-16", "15:00"), 20));
    }

    @Test
    @DisplayName("breakSlots: sem intervalos -> lista vazia")
    void breakSlots_empty() {
        assertThat(QueueUtils.breakSlots(List.of(), LocalDate.parse("2026-06-16"),
                LocalDate.parse("2026-06-18"), at("2026-06-16", "08:00"))).isEmpty();
    }

    // ── Refeicoes Modelo B — janela flexivel (Partner S3, spec de 28/06) ──

    @Test
    @DisplayName("Modelo B: inicio maximo do almoco = janta - 3h (12:00 com janta 18:00 -> 15:00)")
    void latestStart_nextMealMinus3h() {
        var lunch = recurring("12:00", 60);
        var dinner = recurring("18:00", 60);
        assertThat(QueueUtils.latestStart(lunch, List.of(lunch, dinner), TODAY)).isEqualTo(at("2026-06-16", "15:00"));
    }

    @Test
    @DisplayName("Modelo B: refeicoes a menos de 3h uma da outra nao ficam sempre suprimidas (piso = o proprio alvo)")
    void latestStart_neverBeforeTarget() {
        var lunch = recurring("12:00", 60);
        var snack = recurring("13:00", 15);
        assertThat(QueueUtils.latestStart(lunch, List.of(lunch, snack), TODAY)).isEqualTo(at("2026-06-16", "12:00"));
    }

    @Test
    @DisplayName("Modelo B: sem proxima refeicao nem fechamento conhecido, vale o fim do dia")
    void latestStart_noNext_endOfDay() {
        var dinner = recurring("18:00", 60);
        assertThat(QueueUtils.latestStart(dinner, List.of(dinner), TODAY)).isEqualTo(at("2026-06-17", "00:00"));
    }

    @Test
    @DisplayName("Modelo B: almoco nao iniciado as 15:30 (passou de 15:00) some do ETA — antes contava ate a janta")
    void suppressed_leavesEta() {
        var lunch = recurring("12:00", 60);
        var dinner = recurring("18:00", 60);
        var now = at("2026-06-16", "15:30");
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(att(30)), List.of(lunch, dinner), now, 1))
                .as("so o atendimento a frente").isEqualTo(30);
    }

    @Test
    @DisplayName("Modelo B: ainda dentro da janela (14:30) o almoco atrasado segue no ETA")
    void withinWindow_stillCounts() {
        var lunch = recurring("12:00", 60);
        var dinner = recurring("18:00", 60);
        var now = at("2026-06-16", "14:30");
        assertThat(QueueUtils.calculateWaitingTimeForPosition(List.of(att(30)), List.of(lunch, dinner), now, 1))
                .as("almoco (60) projetado agora + o atendimento").isEqualTo(90);
    }

    @Test
    @DisplayName("Modelo B: isSuppressed — passou do inicio maximo sem iniciar; iniciada, feita ou pulada nao conta como suprimida")
    void isSuppressed_rules() {
        var lunch = recurring("12:00", 60);
        var dinner = recurring("18:00", 60);
        var all = List.of(lunch, dinner);
        assertThat(QueueUtils.isSuppressed(lunch, all, at("2026-06-16", "15:30"))).isTrue();
        assertThat(QueueUtils.isSuppressed(lunch, all, at("2026-06-16", "14:59"))).isFalse();
        assertThat(QueueUtils.isSuppressed(dinner, all, at("2026-06-16", "15:30"))).isFalse();

        var skipped = recurring("12:00", 60);
        skipped.skipOn(TODAY);
        assertThat(QueueUtils.isSuppressed(skipped, List.of(skipped, dinner), at("2026-06-16", "15:30"))).isFalse();

        var started = startedAt(at("2026-06-16", "15:10"), 60);
        assertThat(QueueUtils.isSuppressed(started, List.of(started, dinner), at("2026-06-16", "15:30"))).isFalse();
    }

    @Test
    @DisplayName("Modelo B: refeicao TRAVADA no ingresso que depois foi suprimida deixa de contar no wait-time")
    void lockedWait_suppressedMeal_zero() {
        var lunch = recurring("12:00", 60);
        var dinner = recurring("18:00", 60);
        assertThat(QueueUtils.lockedClientWait(List.of(att(30)), 0, List.of(lunch), List.of(lunch, dinner),
                at("2026-06-16", "15:30"))).isEqualTo(30);
        assertThat(QueueUtils.lockedClientWait(List.of(att(30)), 0, List.of(lunch), List.of(lunch, dinner),
                at("2026-06-16", "14:30"))).as("dentro da janela segue travada").isEqualTo(90);
    }

    @Test
    @DisplayName("S10: a espera exibida e a real menos 10 min, com piso 0")
    void displayedWait_buffer() {
        assertThat(QueueUtils.displayedWait(45)).isEqualTo(35);
        assertThat(QueueUtils.displayedWait(10)).isZero();
        assertThat(QueueUtils.displayedWait(4)).as("piso 0").isZero();
        assertThat(QueueUtils.displayedWait(0)).isZero();
    }

    @Test
    @DisplayName("pushPastBreaks: pausa avulsa de ontem 23:44 ainda cobre o pedido das 00:14 (atravessa a meia-noite)")
    void pushPastBreaks_pauseAcrossMidnight() {
        var pause = unexpected(at("2026-06-16", "23:44"), 60);
        assertThat(QueueUtils.pushPastBreaks(at("2026-06-17", "00:14"), 30, List.of(pause)))
                .isEqualTo(at("2026-06-17", "00:44"));
    }

    @Test
    @DisplayName("overlaps: cruzar conta, encostar nao; sem duracao, o mesmo inicio cruza (DEC-515)")
    void overlaps() {
        var ten = at("2026-06-16", "10:00");
        assertThat(QueueUtils.overlaps(ten, 30, at("2026-06-16", "10:15"), 30)).isTrue();
        assertThat(QueueUtils.overlaps(at("2026-06-16", "10:15"), 30, ten, 30)).isTrue();
        assertThat(QueueUtils.overlaps(ten, 30, at("2026-06-16", "10:30"), 30)).isFalse();
        assertThat(QueueUtils.overlaps(at("2026-06-16", "10:30"), 30, ten, 30)).isFalse();
        assertThat(QueueUtils.overlaps(ten, 0, ten, 0)).isTrue();
    }

    @Test
    @DisplayName("firstFree: so anda para depois e ate o limite; nunca adianta; loja fechada ou lugar ocupado, nao ha (DEC-515)")
    void firstFree() {
        var ten = at("2026-06-16", "10:00");
        var limit = ten.plusMinutes(10);
        var before = new QueueUtils.AgendaSlot(at("2026-06-16", "09:40"), 30); // termina 10:10
        assertThat(QueueUtils.firstFree(ten, limit, 30, List.of(), t -> false)).contains(ten);
        assertThat(QueueUtils.firstFree(ten, limit, 30, List.of(before), t -> true)).contains(limit);
        assertThat(QueueUtils.firstFree(ten, limit.minusMinutes(1), 30, List.of(before), t -> true)).isEmpty();
        assertThat(QueueUtils.firstFree(ten, limit, 30, List.of(before), t -> false)).as("loja fechada").isEmpty();
        var after = new QueueUtils.AgendaSlot(at("2026-06-16", "10:25"), 30);
        assertThat(QueueUtils.firstFree(ten, limit, 30, List.of(after), t -> true)).as("so caberia antes").isEmpty();
        assertThat(QueueUtils.firstFree(ten, limit, 30, List.of(before, after), t -> true)).as("sem lugar").isEmpty();
    }
}
