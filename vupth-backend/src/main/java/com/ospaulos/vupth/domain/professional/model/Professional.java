package com.ospaulos.vupth.domain.professional.model;

import com.fasterxml.jackson.annotation.JsonBackReference;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.establishment.model.DayHoursColumns;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.establishment.valueObject.WeekdayHours;
import com.ospaulos.vupth.domain.professional.event.WorkStatusChangedEvent;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.domain.AbstractAggregateRoot;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Setter
@Getter
@Entity
@AllArgsConstructor
@Table(name = "professional")
public class Professional extends AbstractAggregateRoot<Professional> {

    @Id
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "id")
    private BaseUser baseUser;

    @Column(name = "specialty", length = 100, nullable = true)
    private String specialty;

    @Column(name = "is_available", nullable = false)
    private Boolean isAvailable = true;

    /**
     * Status de trabalho (S1): trabalhando / intervalo / indisponivel. Base do {@code open_status}
     * derivado (fatia 2). Nasce {@link ProfessionalStatus#OFF} — um profissional recem-criado nao
     * esta em expediente ate sinalizar. Ver {@link ProfessionalStatus}.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "work_status", nullable = false, length = 20)
    private ProfessionalStatus workStatus = ProfessionalStatus.OFF;

    /**
     * "Fechar fila" (S1 fatia 3): {@code false} = fila fechada para NOVOS clientes (walk-in imediato
     * -> 409 {@code PROFESSIONAL_NOT_ACCEPTING_NEW}); quem ja esta segue sendo atendido (drenagem).
     * Intencao para data futura, guest e aceite de corte NAO passam pelo gate. Fila fechada
     * nao tira o profissional da loja (DEC-586): ele sai em Fora ou no fechamento automatico. Nasce fechada
     * (loja-nasce-fechada-e-reset) e so abre na mao: voltar de OFF nao reabre (09/09).
     */
    @Column(name = "accepting_new", nullable = false)
    private Boolean acceptingNew = false;

    /** DEC-583: o dia que ele fechou para clientes novos no toggle "Agenda liberada"; so vale nessa data. Quem ja agendou continua. */
    @Column(name = "agenda_closed_on")
    private java.time.LocalDate agendaClosedOn;

    /**
     * pix-so-confirma (DEC-129/138): o profissional escolhe oferecer a chave Pix do dono quando nao tem a propria. Padrao
     * desligado: sem chave propria e sem o interruptor, o pagamento nao mostra Pix e o cliente so confirma "ja paguei".
     */
    /** DEC-302: o profissional pediu para nao ver mais o lembrete de liberar a agenda da semana seguinte. */
    @Column(name = "next_week_reminder_hidden", nullable = false)
    private boolean nextWeekReminderHidden;

    @Column(name = "offers_owner_pix", nullable = false)
    private Boolean offersOwnerPix = false;

    /** Fila ou so agenda (D9, por profissional). So troca antes do primeiro cliente na fila do dia. */
    @Enumerated(EnumType.STRING)
    @Column(name = "operation_mode", nullable = false, length = 20)
    private com.ospaulos.vupth.domain.professional.valueObject.OperationMode operationMode =
            com.ospaulos.vupth.domain.professional.valueObject.OperationMode.QUEUE;

    /**
     * Auto-fechamento por horario (S1 fatia 5 / BUG1): instante-limite da carencia de 15min apos o
     * {@code closing_time}. Setado pelo scheduler quando o profissional segue em expediente fora do
     * horario (junto com o prompt "quer fechar?" — WS {@code CLOSING_PROMPT} + push); {@code null} =
     * sem carencia pendente. Vencendo sem sinalizacao: sem nada ativo vira {@code OFF} sozinho; com
     * atendimento/fila, outra carencia e armada ate a fila acabar.
     * Qualquer {@code PATCH /professional/me/status} (sinalizacao) limpa a carencia.
     */
    @Column(name = "closing_grace_until")
    private OffsetDateTime closingGraceUntil;

    /**
     * Contato (telefone/WhatsApp) que o proprio profissional escolhe mostrar ao cliente na tela dele
     * (pedido de 26/09). Nao e o {@code BaseUser.phone}: aquele e da conta e nunca sai publico.
     * {@code null} = nao expoe.
     */
    @Column(name = "contact_phone", length = 20)
    private String contactPhone;

    /** Instagram que o proprio profissional mostra ao cliente (DEC-405); {@code null} = nao mostra. */
    @Column(name = "instagram", length = 100)
    private String instagram;

    /**
     * Interruptor "expor a posicao na fila" (decisao de 05/09): {@code true} (padrao) o cliente ve a
     * posicao; {@code false} ela some de todos os lugares do app do cliente — o tempo estimado fica
     * sempre. O push de "proximo da fila" obedece a ele (QueuePushService).
     */
    @Column(name = "show_position", nullable = false)
    private Boolean showPosition = true;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "establishment_id")
    @JsonBackReference("establishment-professionals")
    private Establishment establishment;

    @OneToMany(mappedBy = "professional", cascade = CascadeType.ALL)
    private List<Attendance> attendances = new ArrayList<>();

    @OneToMany(mappedBy = "professional", cascade = CascadeType.ALL)
    private List<ProfessionalInterval> intervals = new ArrayList<>();

    @OneToMany(mappedBy = "professional", cascade = CascadeType.ALL)
    @org.hibernate.annotations.SQLRestriction("removed_at IS NULL") // DEC-507: o apagado so aparece no historico
    private List<ServiceItem> services = new ArrayList<>();

    /**
     * A agenda do proprio profissional (agenda-do-profissional, Andre 05/10): o mesmo modelo do horario da
     * loja (semana + excecoes por data). Nenhuma linha = nao configurada, e vale o horario da loja. So se le
     * e escreve pelo {@link BusinessHours} ({@link #getWorkingHours} / {@link #applyWorkingHours}).
     */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "professional_weekly_hours", joinColumns = @JoinColumn(name = "professional_id"))
    @MapKeyEnumerated(EnumType.STRING)
    @MapKeyColumn(name = "day_of_week")
    private Map<java.time.DayOfWeek, DayHoursColumns> weeklyHours = new EnumMap<>(java.time.DayOfWeek.class);

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "professional_date_hours", joinColumns = @JoinColumn(name = "professional_id"))
    @MapKeyColumn(name = "hours_date")
    private Map<java.time.LocalDate, DayHoursColumns> dateHours = new HashMap<>();

    /**
     * Agregados denormalizados de avaliacao (item #6). {@code ratingSum} = soma das notas recebidas,
     * {@code ratingCount} = quantidade de votos; media = {@code ratingSum / ratingCount} (ver
     * {@link #getRatingAverage()}). Incrementados a cada {@code AttendanceRating} — evitam rodar
     * {@code AVG()} a cada leitura do card do profissional.
     */
    @Column(name = "rating_sum", nullable = false)
    private long ratingSum = 0L;

    @Column(name = "rating_count", nullable = false)
    private long ratingCount = 0L;

    protected Professional() {};

    public Professional(BaseUser baseUser) {
        this.baseUser = baseUser;
        // O id NAO e atribuido aqui: o @MapsId o deriva do baseUser no persist. Com o id preenchido, o
        // Hibernate 6.6 trata o objeto novo como ja salvo e o merge em cascata falha ("Row was updated or
        // deleted by another transaction"), porque a linha ainda nao existe.
    }

    /** Antes do flush o campo ainda esta nulo; o id e sempre o do usuario (MapsId). */
    public UUID getId() {
        return id != null ? id : (baseUser != null ? baseUser.getId() : null);
    }

    /**
     * Troca o status de trabalho e, se mudou, registra o {@link WorkStatusChangedEvent} — publicado no
     * {@code save} do repositorio. E dele que sai o expediente real dos relatorios (Partner S4).
     */
    public void setWorkStatus(ProfessionalStatus workStatus) {
        ProfessionalStatus from = this.workStatus;
        this.workStatus = workStatus;
        if (from != workStatus) {
            registerEvent(new WorkStatusChangedEvent(getId(),
                    establishment != null ? establishment.getId() : null,
                    from, workStatus, OffsetDateTime.now()));
        }
    }

    public String getName(){
        return this.baseUser.getFirstName();
    }

    /** Registra uma nota (item #6): soma no total e incrementa a contagem de votos. */
    public void addRating(int score) {
        this.ratingSum += score;
        this.ratingCount++;
    }

    /** Media de avaliacao (2 casas) ou {@code null} quando ainda nao ha votos. */
    @Transient
    public Double getRatingAverage() {
        if (ratingCount == 0) {
            return null;
        }
        return Math.round((double) ratingSum / ratingCount * 100.0) / 100.0;
    }

    public void addAttendance(Attendance attendance) {
        attendances.add(attendance);
        attendance.setProfessional(this);
    }

    public void removeAttendance(Attendance attendance) {
        attendances.remove(attendance);
        attendance.setProfessional(null);
    }

    public List<Attendance> getScheduledAttendances() {
        return attendances.stream()
                .filter(a -> a.getStatus() == AttendanceStatus.SCHEDULED)
                .sorted(Comparator.comparing(Attendance::getScheduledTime))
                .collect(Collectors.toList());
    }

    /**
     * Fila de espera completa (item #19): SCHEDULED + LATE, ordenada por scheduledTime.
     * O cliente marcado como LATE (atrasado) NAO sai da fila — apenas cai de posicao — entao
     * precisa participar da renormalizacao de horarios junto com os SCHEDULED, mantendo sua
     * posicao relativa (senao o horario antigo congelado o jogaria pro fim da fila).
     */
    public List<Attendance> getWaitingAttendances() {
        return attendances.stream()
                .filter(a -> a.getStatus() == AttendanceStatus.SCHEDULED
                        || a.getStatus() == AttendanceStatus.LATE)
                .sorted(Comparator.comparing(Attendance::getScheduledTime))
                .collect(Collectors.toList());
    }

    /**
     * Atendimento "atual" do profissional: o IN_PROGRESS ou, na ausencia dele, o PAUSED
     * (Partner BUG7). Um atendimento pausado continua sendo o atual — exposto e retomavel —
     * ate resume/finish; sem esse fallback ele sumia de todos os read-models (orfao) e o
     * profissional nao conseguia retomar. Tambem serve de guarda ("ja tem atendimento ativo"):
     * nao se inicia um novo enquanto ha um pausado.
     */
    public Optional<Attendance> getCurrentAttendance() {
        return attendances.stream()
                .filter(a -> a.getStatus() == AttendanceStatus.IN_PROGRESS)
                .findFirst()
                .or(() -> attendances.stream()
                        .filter(a -> a.getStatus() == AttendanceStatus.PAUSED)
                        .findFirst());
    }

    // Or more generic if other statuses are needed
    public Optional<Attendance> getAttendanceByStatus(AttendanceStatus status) {
        return attendances.stream()
                .filter(a -> a.getStatus() == status)
                .findFirst();
    }

    public BigDecimal getTotalRevenue() {
        return attendances.stream()
                .filter(a -> a.getStatus() == AttendanceStatus.FINISHED)
                .map(Attendance::getTotalValue)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Disponivel = em expediente agora; a tela le isto, entao quem esta Fora aparece indisponivel (loja-nasce-fechada-e-reset). */
    public Boolean getIsAvailable() {
        return Boolean.TRUE.equals(isAvailable) && workStatus != null && workStatus.countsAsOpen();
    }

    /** O estado de quem nao esta na loja: Fora, fila fechada e sem carencia pendente. Idempotente. */
    public void resetOperational() {
        setWorkStatus(ProfessionalStatus.OFF);
        this.acceptingNew = false;
        this.closingGraceUntil = null;
    }

    /*
    TODO:
     calcular tempo de fila para agendados
     ATTENDANCE TEM APENAS LISTA DE ATENDIMENTOS AGENDADOS PRECISAMOS DO IN_PROGRESS
     */

    public BusinessHours getWorkingHours() {
        List<WeekdayHours> week = weeklyHours.entrySet().stream()
                .map(e -> new WeekdayHours(e.getKey(), e.getValue().toDayHours()))
                .toList();
        Map<java.time.LocalDate, DayHours> exceptions = new HashMap<>();
        dateHours.forEach((date, columns) -> exceptions.put(date, columns.toDayHours()));
        return BusinessHours.of(week, exceptions);
    }

    public void applyWorkingHours(BusinessHours hours) {
        weeklyHours.clear();
        hours.week().forEach(w -> weeklyHours.put(w.day(), DayHoursColumns.from(w.hours())));
        dateHours.clear();
        hours.allExceptions().forEach((date, h) -> dateHours.put(date, DayHoursColumns.from(h)));
    }

    /**
     * O cliente agenda direto nesta data? Com a semana montada, se o dia esta aberto nela. DEC-484 (Andre, 23/12, altera o
     * abrir-dia-sem-semana): sem a semana, se ele abriu a data a mao ou aceitou uma solicitacao dela.
     * DEC-456 (Andre, 22/12, altera a DEC-302): a loja aberta hoje libera a agenda de hoje de quem nao montou a semana.
     * DEC-577 (Andre, 26/12): quem montou a semana e abriu num dia fechado dela tambem libera o dia ({@link #openedOnClosedDay}).
     */
    public boolean isAgendaReleasedOn(java.time.LocalDate date) {
        return !hasClosedAgendaOn(date) && isAgendaOpenOn(date);
    }

    /**
     * Ele fechou este dia para clientes novos: agendar vira solicitar. Ganha da loja aberta e da semana. So agenda: o toggle "Agenda
     * liberada" (DEC-583). Fila e agenda: o toggle da fila (DEC-585), e vale o resto do dia mesmo que ele va embora.
     */
    public boolean hasClosedAgendaOn(java.time.LocalDate date) {
        return date.equals(agendaClosedOn) || isInWithQueueClosedOn(date);
    }

    /** DEC-585: hoje, na loja, com a fila fechada. Fora nao conta: quem ainda nao chegou segue agendando pela semana dele. */
    private boolean isInWithQueueClosedOn(java.time.LocalDate date) {
        return operationMode != com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY
                && Boolean.FALSE.equals(acceptingNew) && workStatus != null && workStatus.countsAsOpen()
                && date.equals(com.ospaulos.vupth.domain.shared.BusinessClock.today(zone()));
    }

    /**
     * Abrir a loja (de Fora para em expediente) libera a agenda de hoje de quem so usa agenda, mesmo que ele a tenha fechado antes: e o
     * que a confirmacao do app diz (DEC-582/587). Voltar do intervalo nao e abrir. Com fila, quem manda e o toggle da fila (DEC-585).
     */
    public void releaseAgendaOnOpening(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus target) {
        if (operationMode == com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY
                && target.countsAsOpen() && (workStatus == null || !workStatus.countsAsOpen())) {
            agendaClosedOn = null;
        }
    }

    /** O dia esta aberto na agenda, sem olhar o toggle: vale para quem ja agendou e muda o horario. */
    public boolean isAgendaOpenOn(java.time.LocalDate date) {
        BusinessHours own = getWorkingHours();
        DayHours day = own.on(date);
        return day != null && !day.closed()
                || (own.isConfigured() ? openedOnClosedDay(own, date) : isStoreOpenOn(date));
    }

    /**
     * DEC-577: hoje e dia fechado na semana dele, mas ele esta em expediente com a loja aberta. Vale o expediente DELE: a loja aberta
     * por um colega nao tira a folga. Loja que tambem fecha hoje nao da horario: quem define e o "Horario de hoje" (DEC-476).
     */
    private boolean openedOnClosedDay(BusinessHours own, java.time.LocalDate date) {
        return own.isConfigured() && own.on(date).closed() && workStatus != null && workStatus.countsAsOpen()
                && isStoreOpenOn(date) && !storeClosesOn(date);
    }

    private boolean storeClosesOn(java.time.LocalDate date) {
        DayHours store = establishment.getBusinessHours().on(date);
        return store != null && store.closed();
    }

    /** A semana dele; no dia fechado que ele abriu (DEC-577), o horario de hoje e o da loja (o dia todo se ela nao configurou). */
    public BusinessHours getBookableHours() {
        BusinessHours own = getWorkingHours();
        java.time.LocalDate today = com.ospaulos.vupth.domain.shared.BusinessClock.today(zone());
        if (!openedOnClosedDay(own, today)) {
            return own;
        }
        DayHours store = establishment.getBusinessHours().on(today);
        return own.withException(today, store != null ? store
                : DayHours.open(java.time.LocalTime.MIDNIGHT, java.time.LocalTime.of(23, 59)), today);
    }

    /**
     * DEC-461 (opcao A): folga e o dia fechado na semana que ele montou. Nao recebe solicitacao; salvo hoje com a loja aberta
     * (DEC-456). Sem a semana montada nao ha folga: todo dia nao liberado segue "solicitar".
     */
    public boolean isDayOffOn(java.time.LocalDate date) {
        BusinessHours own = getWorkingHours();
        return own.isConfigured() && own.on(date).closed() && !isStoreOpenOn(date);
    }

    /** DEC-456: a data e hoje e a loja esta aberta agora (so hoje: a loja aberta nao libera outro dia). */
    public boolean isStoreOpenOn(java.time.LocalDate date) {
        return date.equals(com.ospaulos.vupth.domain.shared.BusinessClock.today(zone()))
                && establishment != null && establishment.isOpenNow();
    }

    /**
     * PAR-19: a hora em que o expediente de agora fecha ("Trabalhando até 18:00"); null se ele esta Fora ou o dia nao tem hora de
     * fechar. A hora dele na data ganha da hora da loja, como no fechamento automatico; de madrugada, vale a virada da vespera.
     */
    public java.time.LocalTime closingTimeAt(java.time.LocalDate date, java.time.LocalTime time) {
        if (workStatus == null || !workStatus.countsAsOpen()) {
            return null;
        }
        DayHours yesterday = scheduleOn(date.minusDays(1));
        if (yesterday != null && yesterday.crossesMidnight() && time.isBefore(yesterday.closes())) {
            return yesterday.closes();
        }
        DayHours today = scheduleOn(date);
        return today == null || today.isAllDay() ? null : today.closes();
    }

    private DayHours scheduleOn(java.time.LocalDate date) {
        DayHours own = getWorkingHours().on(date);
        if (own != null && !own.closed()) {
            return own;
        }
        DayHours store = establishment == null ? null : establishment.getBusinessHours().on(date);
        return store == null || store.closed() ? null : store;
    }

    /** O fuso da loja dele (DEC-519); sem loja, o da operacao. */
    public java.time.ZoneId zone() {
        return com.ospaulos.vupth.domain.shared.BusinessClock.orDefault(establishment != null ? establishment.zone() : null);
    }

    /** O horario que vale de fato: a intersecao do da loja com o dele (agenda-do-profissional). */
    public BusinessHours getEffectiveHours() {
        return BusinessHours.effective(
                establishment != null ? establishment.getBusinessHours() : BusinessHours.notConfigured(),
                getBookableHours());
    }
}
