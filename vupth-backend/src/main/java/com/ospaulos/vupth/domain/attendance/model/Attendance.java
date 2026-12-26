package com.ospaulos.vupth.domain.attendance.model;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.valueObject.PriceSplit;
import com.ospaulos.vupth.domain.professional.model.Professional;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Getter
@Setter
@Entity
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "ATTENDANCE")
public class Attendance implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "establishment_id", nullable = false)
    private Establishment establishment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id")
    private Client client;

    @Column(name = "guest_name")
    private String guestName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "professional_id", nullable = false)
    private Professional professional;

    @ManyToMany
    @JoinTable(
            name = "attendance_service_item",
            joinColumns = @JoinColumn(name = "attendance_id"),
            inverseJoinColumns = @JoinColumn(name = "service_item_id")
    )
    private List<ServiceItem> serviceItems = new ArrayList<>();

    @Column(name = "duration_minutes")
    private Integer durationInMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AttendanceStatus status;

    /**
     * guardar-dados-do-painel (Andre, 08/11): a saida da fila sem atendimento (o cliente cancelou ou saiu, ou a loja tirou). A hora, a
     * posicao e o horario previsto naquele momento; e a base da "desistencia da fila" do painel. Dado que nao e guardado nao volta.
     */
    @Column(name = "left_at")
    private OffsetDateTime leftAt;
    @Column(name = "left_position")
    private Integer leftPosition;
    @Column(name = "left_expected_start")
    private OffsetDateTime leftExpectedStart;

    /** A resposta do cliente a queda brusca (DEC-128): OK, NEED_TIME, PASS_TURN, LEFT ou VACANCY_TAKEN (outro levou a vaga). */
    @Column(name = "sudden_drop_response", length = 16)
    private String suddenDropResponse;
    @Column(name = "sudden_drop_response_at")
    private OffsetDateTime suddenDropResponseAt;

    /** Troca o estado e, se o atendimento saiu da espera sem ser atendido, carimba a hora e o horario previsto da saida. */
    public void setStatus(AttendanceStatus status) {
        boolean wasWaiting = this.status == AttendanceStatus.SCHEDULED || this.status == AttendanceStatus.LATE;
        if (wasWaiting && (status == AttendanceStatus.CANCELLED || status == AttendanceStatus.REMOVED) && this.leftAt == null) {
            this.leftAt = OffsetDateTime.now();
            this.leftExpectedStart = this.scheduledTime;
            if (this.suddenDropAt != null && this.suddenDropResponse == null) {
                recordSuddenDropResponse("LEFT", this.leftAt);
            }
        }
        this.status = status;
    }

    /** Guarda a primeira resposta a queda brusca aberta. */
    public void recordSuddenDropResponse(String response, OffsetDateTime at) {
        this.suddenDropResponse = response;
        this.suddenDropResponseAt = at;
    }

    @Column(name = "scheduled_time", nullable = false)
    private OffsetDateTime scheduledTime;

    @Column(name = "estimated_minutes", nullable = false)
    private Integer estimatedMinutes;

    /**
     * Refeicoes (recorrentes) que estavam no ETA do cliente NO INGRESSO (item #37 — lock).
     * Travadas aqui para nao sairem do ETA dele por ritmo da fila; cada uma soma sua
     * {@code durationMinutes} (exceto se pulada no dia, #41 / removida). Ver
     * {@code QueueUtils.lockedClientWait}. So usada no ETA individual do cliente.
     */
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "attendance_locked_intervals",
            joinColumns = @JoinColumn(name = "attendance_id"))
    @Column(name = "interval_id", nullable = false)
    private Set<UUID> lockedIntervalIds = new HashSet<>();

    @Column(name = "total_value", nullable = false, precision = 10, scale = 2)
    private BigDecimal totalValue;

    /**
     * tres-faltas-pagar-adiantado (DEC-105/115): agendamento de cliente com tres ocorrencias. Agendar segue livre; o cliente mostra
     * ao profissional que pagou e o profissional confirma o recebimento antes, na hora ou depois. Nunca true em loja de teste.
     */
    @Column(name = "prepay_required", nullable = false)
    private boolean prepayRequired = false;

    /** Cupom ativado usado neste corte (cupom-ativado-em-configuracoes); nulo = sem cupom. */
    @Column(name = "coupon_campaign_id")
    private UUID couponCampaignId;

    /**
     * Desconto do cupom. O {@code totalValue} segue sendo o preco cheio (a divisao soma ele); o cliente paga
     * {@link #getAmountDue()} e o app repassa o desconto ao profissional.
     */
    @Column(name = "discount", nullable = false, precision = 10, scale = 2)
    private BigDecimal discount = BigDecimal.ZERO;
    /**
     * encaixe-diluido (DEC-136/190): o adicional negociado no encaixe, na mesma cobranca do corte e sem relacao com o preco. Metade do
     * profissional ({@link #getFitInProfessionalShare()}), metade do app ({@link #getFitInAppShare()}). Zero fora do encaixe.
     */
    @Column(name = "fit_in_extra", nullable = false, precision = 10, scale = 2)
    private BigDecimal fitInExtra = BigDecimal.ZERO;

    /** DEC-127: quando o profissional iniciou o corte com promocao; so entao ela conta para o cliente (pedido so reserva). */
    @Column(name = "coupon_counted_at")
    private OffsetDateTime couponCountedAt;

    /**
     * DEC-128 (queda brusca, limiares finais de 29/10): medida pela espera ANTERIOR, a estimativa caiu {@value #SUDDEN_DROP_LONG_MINUTES}
     * min de uma vez se ela era de {@value #SUDDEN_DROP_ZONE_MINUTES} min ou mais, ou {@value #SUDDEN_DROP_SHORT_MINUTES} min se era de menos.
     * So conta se a espera NOVA ficou abaixo de {@value #SUDDEN_DROP_ZONE_MINUTES} min (acima disso nao ha multa). Guarda o momento, a
     * estimativa antiga, quantas vezes ja caiu (limite de {@value #SUDDEN_DROP_MAX}) e se o aviso ja saiu. Sair ou cancelar dentro de
     * {@value #SUDDEN_DROP_WINDOW_MINUTES} min nao gera multa; aceitar o horario novo (ou o "ok") encerra a janela.
     */
    public static final int SUDDEN_DROP_LONG_MINUTES = 30;
    public static final int SUDDEN_DROP_SHORT_MINUTES = 20;
    public static final int SUDDEN_DROP_ZONE_MINUTES = 60;
    /** Espera anterior de 2h30 ou mais: a queda nao e avisada (Andre, 29/10). */
    public static final int SUDDEN_DROP_NO_NOTICE_FROM_MINUTES = 150;
    public static final int SUDDEN_DROP_WINDOW_MINUTES = 20;
    public static final int SUDDEN_DROP_MAX = 3;

    @Column(name = "sudden_drop_at")
    private OffsetDateTime suddenDropAt;

    @Column(name = "sudden_drop_from")
    private OffsetDateTime suddenDropFrom;

    @Column(name = "sudden_drop_count", nullable = false)
    private int suddenDropCount = 0;

    @Column(name = "sudden_drop_notified", nullable = false)
    private boolean suddenDropNotified = false;

    /** A espera nova ficou abaixo de 1 h: so entao a janela de 20 min sem multa vale (o aviso sai de qualquer jeito). */
    @Column(name = "sudden_drop_in_zone", nullable = false)
    private boolean suddenDropInZone = false;

    /** Ate quando vale a janela sem multa; nulo se nao ha queda aberta. */
    @Transient
    public OffsetDateTime getSuddenDropWindowUntil() {
        return suddenDropAt == null ? null : suddenDropAt.plusMinutes(SUDDEN_DROP_WINDOW_MINUTES);
    }

    /** Os 20 min da queda ainda correm: o aviso e as opcoes valem. */
    @Transient
    public boolean isSuddenDropNoticeOpen(OffsetDateTime now) {
        OffsetDateTime until = getSuddenDropWindowUntil();
        return until != null && now.isBefore(until);
    }

    /** Sair ou cancelar nao gera multa: os 20 min correm e a espera nova ficou abaixo de 1 h. */
    @Transient
    public boolean isSuddenDropWindowOpen(OffsetDateTime now) {
        return suddenDropInZone && isSuddenDropNoticeOpen(now);
    }

    /** DEC-127: o que o profissional disse ter recebido no Recebi; nulo = o valor com desconto ({@link #getAmountDue()}). */
    @Column(name = "received_amount", precision = 10, scale = 2)
    private BigDecimal receivedAmount;

    /**
     * Divisao do preco CONGELADA na criacao (Receita LIQUIDA): a soma, servico a servico, do que o
     * profissional recebe, dos 4% da empresa de pagamento e da parte do app. As tres somam o
     * {@code totalValue}. Nulas quando algum servico e legado (sem recebe) — meia soma seria um
     * numero com cara de dado. So o {@link #onCreate} e o {@link #addServiceItems} escrevem aqui.
     */
    @Setter(AccessLevel.NONE)
    @Column(name = "pro_receives", precision = 10, scale = 2)
    private BigDecimal proReceives;

    @Setter(AccessLevel.NONE)
    @Column(name = "intermediary_fee", precision = 10, scale = 2)
    private BigDecimal intermediaryFee;

    @Setter(AccessLevel.NONE)
    @Column(name = "platform_fee", precision = 10, scale = 2)
    private BigDecimal platformFee;

    /**
     * Encaixe (item #38): marca este atendimento como "encaixado" no meio da fila. Enquanto
     * espera (SCHEDULED), ele NAO contribui o tempo cheio (D) para o ETA dos clientes de tras —
     * contribui um valor RAMPADO que sobe de 0 ate D conforme a fila anda, para que o tempo do
     * encaixe seja absorvido sem solavanco. Ver {@code QueueUtils.effectiveEstimatedMinutes}.
     */
    @Column(name = "is_fit", nullable = false)
    private boolean fit = false;

    /**
     * Encaixe (item #38): numero de clientes que estavam a frente NO INSTANTE do encaixe
     * (o "length inicial"). E o divisor do ramp: cada cliente que sai da frente libera uma
     * fatia de {@code D / fitAheadLength}. Null quando {@code fit == false}.
     */
    @Column(name = "fit_ahead_length")
    private Integer fitAheadLength;

    /**
     * Intencao de fila com horario-alvo (item #40, Opcao B): marca este atendimento como
     * INTENCAO (ainda nao confirmado). Enquanto {@code isIntent}, ele ordena pelo {@code targetTime}
     * e CEDE a vez a quem chega depois — desde que o atendimento previsto da posicao dele ainda
     * seja ANTES do alvo. Quando o previsto encosta/cruza o alvo, vira confirmado
     * ({@code isIntent=false}) automaticamente. O status permanece {@code SCHEDULED}.
     * Ver {@code QueueUtils.isTargetFeasible}/{@code shouldConfirmIntent}/{@code assignAgendaSlot}.
     */
    @Column(name = "is_intent", nullable = false)
    private boolean intent = false;

    /**
     * Intencao de fila (item #40): horario-alvo escolhido pelo cliente (ex.: 17:00). Null quando
     * {@code intent == false}. A ordenacao da fila de espera usa este horario para a intencao
     * (em vez do {@code scheduledTime}), e a confirmacao dispara quando o previsto o alcanca.
     */
    @Column(name = "target_time")
    private OffsetDateTime targetTime;

    /**
     * agenda-pelo-profissional (DEC-299): o profissional marcou este horario. Horario garantido: bloqueia o mesmo horario no app do
     * cliente, e na entrada da fila quem nao marcou so fica na frente se o servico terminar antes dele.
     */
    @Column(name = "booked_by_professional", nullable = false)
    private boolean bookedByProfessional = false;

    /** DEC-313: a tolerancia padrao do agendado (min): quem e da fila so passa a frente se ele ainda comecar ate horario + ela. */
    public static final int DEFAULT_WAIT_TOLERANCE_MINUTES = 30;

    /** DEC-313: a tolerancia escolhida por quem agendou (cliente ou profissional); nula = o padrao. */
    @Column(name = "wait_tolerance_minutes")
    private Integer waitToleranceMinutes;

    /** A tolerancia que vale para este agendado: a escolhida, ou o padrao. */
    public int effectiveWaitToleranceMinutes() {
        return waitToleranceMinutes != null ? waitToleranceMinutes : DEFAULT_WAIT_TOLERANCE_MINUTES;
    }

    /** Telefone opcional de quem o profissional agendou sem app. */
    @Column(name = "guest_phone", length = 20)
    private String guestPhone;

    /**
     * Intencao de atendimento (backlog #4 / status {@link AttendanceStatus#INTENTION}): horario
     * PRETENDIDO pelo cliente (ex.: 17:00 de amanha). Preenchido apenas quando o atendimento nasce
     * como INTENTION (fora da fila). Diferente do {@code targetTime} do #40 (que vive DENTRO da fila
     * como flag {@code is_intent} sobre um SCHEDULED): a INTENTION so entra na fila ao ser promovida.
     * Null nos atendimentos normais.
     */
    @Column(name = "desired_time")
    private OffsetDateTime desiredTime;

    /**
     * Ate quando o cliente sai da fila de graca (D4, tolerancia de 24/09). Gravado no ingresso, pela
     * espera prevista naquele momento ({@code ExitPenaltyRule}); nao se recalcula depois — a janela
     * prometida na entrada e a que vale. Null nos atendimentos anteriores a regra.
     */
    @Column(name = "tolerance_until")
    private OffsetDateTime toleranceUntil;

    /**
     * Horario de atendimento prometido na entrada (entrada + espera comunicada) — D4. O profissional so
     * marca o cliente atrasado 5 min depois dele (e da chegada da vez), para ninguem ser punido por nao
     * estar la antes do que lhe foi dito. Null nos atendimentos anteriores a regra.
     */
    @Column(name = "promised_time")
    private OffsetDateTime promisedTime;

    /**
     * So na resposta do agendamento por horario-alvo: o horario pedido caia numa refeicao/pausa e foi
     * empurrado para o fim dela (Client 03/07). Nao persiste — e o aviso daquela resposta.
     */
    @Transient
    private boolean placedAfterBreak;

    /**
     * Quantas marcacoes de atraso deste atendimento entraram no contador do cliente (D4) — as feitas
     * depois da tolerancia. O undo-late desconta exatamente estas.
     */
    @Column(name = "counted_lates", nullable = false)
    private int countedLates = 0;

    /**
     * Notificacoes push (backlog #1): true depois que este atendimento ja recebeu o push
     * "voce e o proximo" ao alcancar a frente da fila. Evita reenviar a cada nova mutacao
     * enquanto continua na frente. Ver {@code QueuePushService.notifyNextInLine}.
     */
    @Column(name = "next_notified", nullable = false)
    private boolean nextNotified = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "start_time")
    private OffsetDateTime startTime;

    @Column(name = "end_time")
    private OffsetDateTime endTime;

    @Column(name = "paused_duration_minutes")
    private Integer pausedDurationInMinutes = 0;

    @Column(name = "is_timer_active")
    private Boolean isTimerActive = false;

    @Column(name = "last_pause_time")
    private OffsetDateTime lastPauseTime;

    /** deixar-agindo (DEC-539/540): a aplicacao, que ocupa o profissional no comeco, congelada na criacao; nulo = o total. */
    @Column(name = "application_minutes")
    private Integer applicationMinutes;

    /** A finalizacao, que ocupa o profissional no fim (DEC-555), congelada na criacao; nulo = nao tem. */
    @Setter(AccessLevel.NONE)
    @Column(name = "finishing_minutes")
    private Integer finishingMinutes;

    /** Preenchidos so enquanto age; o fim e lembrete, nada acontece sozinho. */
    @Setter(AccessLevel.NONE)
    @Column(name = "processing_started_at")
    private OffsetDateTime processingStartedAt;

    @Setter(AccessLevel.NONE)
    @Column(name = "processing_ends_at")
    private OffsetDateTime processingEndsAt;

    /** Minutos agindo ja encerrados: nao contam como servico. */
    @Setter(AccessLevel.NONE)
    @Column(name = "processed_minutes")
    private Integer processedMinutes;

    @Setter(AccessLevel.NONE)
    @Column(name = "review_count")
    private Integer reviewCount;

    /** Os minutos de servico que ja havia quando a ultima revisao, ou a finalizacao, comecou. */
    @Setter(AccessLevel.NONE)
    @Column(name = "service_minutes_before_review")
    private Integer serviceMinutesBeforeReview;

    /** Preenchido so durante a finalizacao (DEC-555); voltar a agir limpa. */
    @Setter(AccessLevel.NONE)
    @Column(name = "finishing_started_at")
    private OffsetDateTime finishingStartedAt;

    /** Em quem foi pausado por uma revisao: o atendimento revisado. */
    @Column(name = "paused_by_review_of")
    private java.util.UUID pausedByReviewOf;

    /**
     * pagamento-pix (10/10): a flag do pagamento, ao lado do {@link #status} — o cliente paga antes ou
     * depois do atendimento. Nasce {@code PENDING} na criacao ({@link #onCreate}); {@code null} nos
     * atendimentos anteriores a este campo. Para mostrar, use {@link #getEffectivePaymentStatus()}.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 30)
    private com.ospaulos.vupth.domain.payment.PaymentStatus paymentStatus;

    /**
     * Atendimento de teste (DEC-106, piloto): criado com um teste ativo na loja, marcado na criacao e nunca alterado.
     * Tudo funciona como sempre (o profissional toca "Recebi"), mas fica fora do livro-caixa e do dinheiro real do painel.
     */
    @Column(name = "test", nullable = false)
    private boolean test;

    /** codigo-de-inicio (DEC-303): o codigo de 3 digitos que o cliente informa ao profissional. Nulo ate o app do cliente pedir. */
    @Column(name = "start_code", length = 3)
    private String startCode;

    /** Tentativas erradas do codigo; no teto, so o "Iniciar sem codigo". */
    @Column(name = "start_code_attempts", nullable = false)
    private int startCodeAttempts;

    /** O profissional iniciou sem o codigo, com motivo (DEC-303). */
    @Column(name = "started_without_code", nullable = false)
    private boolean startedWithoutCode;

    @Column(name = "start_without_code_reason", length = 300)
    private String startWithoutCodeReason;

    /** A resposta do cliente ao inicio sem codigo: nulo = nao respondeu; false = contestou. */
    @Column(name = "start_client_confirmed")
    private Boolean startClientConfirmed;

    /** DEC-303: iniciado sem codigo e sem a confirmacao do cliente, o corte nao rende cupom, bonificacao nem premio. */
    public boolean benefitsOnHold() {
        return startedWithoutCode && !Boolean.TRUE.equals(startClientConfirmed);
    }

    /** A rodada de teste (test_run) a que este atendimento pertence; nulo fora de teste. */
    @Column(name = "test_run_id")
    private UUID testRunId;

    /** Como o profissional disse que recebeu (DEC-85): PIX, CARTAO, DINHEIRO ou NOTA. Nulo = nao informado. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 10)
    private com.ospaulos.vupth.domain.payment.PaymentMethod paymentMethod;

    /** A cobranca Pix do Asaas deste atendimento (asaas-sandbox-no-fluxo, DEC-119); nulo = vale o Pix do profissional. */
    @Column(name = "asaas_payment_id", length = 60)
    private String asaasPaymentId;

    /** SANDBOX ou REAL: o modo em que a cobranca nasceu; ela termina nele mesmo que a conexao mude depois. */
    @Column(name = "asaas_mode", length = 10)
    private String asaasMode;

    @Column(name = "asaas_status", length = 40)
    private String asaasStatus;

    /** Quanto a cobranca do Asaas manda ao profissional (split, ja sem a tarifa); 0 = sem divisao. Nulo = sem cobranca. */
    @Column(name = "asaas_split_amount", precision = 10, scale = 2)
    private BigDecimal asaasSplitAmount;

    /** estorno-asaas-casos (DEC-137): quando a cobranca paga foi estornada e por que o atendimento nao houve. */
    @Column(name = "refunded_at")
    private OffsetDateTime refundedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "refund_reason", length = 30)
    private com.ospaulos.vupth.domain.payment.RefundReason refundReason;

    /** O pagamento vai (ou foi) pelo Asaas: ha cobranca que nao foi cancelada/apagada. */
    @Transient
    public boolean isViaGateway() {
        return asaasPaymentId != null && asaasSplitAmount != null && !"DELETED".equals(asaasStatus);
    }

    @Column(name = "asaas_pix_payload", columnDefinition = "TEXT")
    private String asaasPixPayload;

    @Column(name = "asaas_pix_image", columnDefinition = "TEXT")
    private String asaasPixImage;

    @Column(name = "asaas_invoice_url", length = 500)
    private String asaasInvoiceUrl;

    /** Quando o cliente tocou "Ja paguei". */
    @Column(name = "payment_claimed_at")
    private OffsetDateTime paymentClaimedAt;

    /** Quando o profissional (ou o dono) tocou "Recebi". */
    @Column(name = "payment_confirmed_at")
    private OffsetDateTime paymentConfirmedAt;

    /** Quando o profissional (ou o dono) disse que nao recebeu (DEC-531); o "Recebi" e o Pix pago pelo app limpam. */
    @Column(name = "payment_not_received_at")
    private OffsetDateTime paymentNotReceivedAt;

    /** Gravado na conclusao: o pagamento era para ser pelo Pix do app (DEC-531). Nulo ou falso = direto ao profissional. */
    @Column(name = "payment_via_app")
    private Boolean paymentViaApp;

    /**
     * pagamento-declarado-contestavel (BAK-16, F4): quem marcou o "Recebi" e de qual aparelho (nulo = quitado pelo gateway),
     * quando o cliente confirmou e a contestacao dele. Declarado = PAID marcado por uma pessoa e sem a confirmacao do cliente.
     */
    @Column(name = "payment_marked_by")
    private java.util.UUID paymentMarkedBy;

    @Column(name = "payment_marked_device", length = 200)
    private String paymentMarkedDevice;

    @Column(name = "payment_client_ack_at")
    private OffsetDateTime paymentClientAckAt;

    @Column(name = "payment_contested_at")
    private OffsetDateTime paymentContestedAt;

    @Column(name = "payment_contest_reason", length = 300)
    private String paymentContestReason;

    /** PAID marcado por uma pessoa e o cliente ainda nao confirmou (nem contestou). */
    public boolean isPaymentDeclared() {
        return paymentStatus == com.ospaulos.vupth.domain.payment.PaymentStatus.PAID
                && paymentMarkedBy != null && paymentClientAckAt == null;
    }

    /**
     * Na criacao o preco e CONGELADO: total e divisao saem dos servicos deste momento. Preco de
     * servico muda; o que foi cobrado naquele dia nao pode mudar junto.
     */
    @PrePersist
    public void onCreate() {
        if (this.scheduledTime == null) {
            this.scheduledTime = OffsetDateTime.now();
        }
        calculateEstimatedMinutes();
        calculateTotalValue();
        freezePriceSplit();
        assertTotalValue();
        if (this.paymentStatus == null) {
            this.paymentStatus = com.ospaulos.vupth.domain.payment.PaymentStatus.PENDING;
        }
    }

    /**
     * O pagamento como os apps o veem: cancelado ou retirado ainda {@code PENDING} nao tem o que cobrar
     * e sai como {@code null}; com "Ja paguei" ou "Recebi", fica (registro de que houve pagamento).
     */
    @Transient
    public com.ospaulos.vupth.domain.payment.PaymentStatus getEffectivePaymentStatus() {
        if (paymentStatus == com.ospaulos.vupth.domain.payment.PaymentStatus.PENDING
                && status != null && status.leftWithoutService()) {
            return null;
        }
        return paymentStatus;
    }

    /**
     * Na atualizacao NADA de preco e recalculado — antes o total era refeito a cada escrita a partir
     * do preco ATUAL dos servicos, e um start depois de uma troca de preco reescrevia a historia.
     * So um atendimento sem total (linha antiga) recebe o calculo.
     */
    @PreUpdate
    public void onUpdate() {
        if (this.scheduledTime == null) {
            this.scheduledTime = OffsetDateTime.now();
        }
        calculateEstimatedMinutes();
        if (this.totalValue == null) {
            calculateTotalValue();
        }
        assertTotalValue();
    }

    private void assertTotalValue() {
        if (this.serviceItems != null && !this.serviceItems.isEmpty() &&
                (this.totalValue == null || this.totalValue.compareTo(BigDecimal.ZERO) == 0)) {
            throw new IllegalStateException("Total attendance value cannot be zero when service items are associated.");
        }
    }

    private void freezePriceSplit() {
        this.proReceives = null;
        this.intermediaryFee = null;
        this.platformFee = null;
        if (this.serviceItems == null || this.serviceItems.isEmpty()) {
            return;
        }
        BigDecimal pro = BigDecimal.ZERO;
        BigDecimal intermediary = BigDecimal.ZERO;
        BigDecimal platform = BigDecimal.ZERO;
        for (ServiceItem item : this.serviceItems) {
            PriceSplit split = item == null ? null : item.getPriceSplit();
            if (split == null) {
                return;
            }
            pro = pro.add(split.proReceives());
            intermediary = intermediary.add(split.intermediaryFee());
            platform = platform.add(split.platformFee());
        }
        this.proReceives = pro;
        this.intermediaryFee = intermediary;
        this.platformFee = platform;
    }

    /**
     * Adicionar servico a atendimento ja na fila (adicionar-servico-na-fila, Client C8). O preco dos
     * itens novos e congelado agora e SOMADO ao que ja estava congelado — o total antigo nao e
     * recalculado (ver {@link #onUpdate}). A divisao (pro/intermediario/plataforma) so continua se o
     * atendimento e todos os itens novos a tem; senao fica nula, como no {@link #freezePriceSplit}.
     *
     * @return os minutos acrescentados a estimativa
     */
    public int addServiceItems(List<ServiceItem> items) {
        int addedMinutes = 0;
        if (this.applicationMinutes != null || hasApplication(items)) {
            this.applicationMinutes = getOccupiedMinutes() + occupiedMinutes(items);
            this.finishingMinutes = noneIfZero(getFinishingTotalMinutes() + finishingMinutes(items));
        }
        BigDecimal addedValue = BigDecimal.ZERO;
        boolean splitKept = this.proReceives != null;
        BigDecimal pro = splitKept ? this.proReceives : null;
        BigDecimal intermediary = splitKept ? this.intermediaryFee : null;
        BigDecimal platform = splitKept ? this.platformFee : null;
        for (ServiceItem item : items) {
            this.serviceItems.add(item);
            addedMinutes += item.getEstimatedMinutes() != null ? item.getEstimatedMinutes() : 0;
            if (item.getPrice() != null && item.getPrice().compareTo(BigDecimal.ZERO) > 0) {
                addedValue = addedValue.add(item.getPrice());
            }
            PriceSplit split = item.getPriceSplit();
            if (split == null) {
                splitKept = false;
            } else if (splitKept) {
                pro = pro.add(split.proReceives());
                intermediary = intermediary.add(split.intermediaryFee());
                platform = platform.add(split.platformFee());
            }
        }
        this.estimatedMinutes = getEstimatedTotalMinutes() + addedMinutes;
        this.totalValue = getTotalValue().add(addedValue);
        this.proReceives = splitKept ? pro : null;
        this.intermediaryFee = splitKept ? intermediary : null;
        this.platformFee = splitKept ? platform : null;
        return addedMinutes;
    }

    protected void calculateEstimatedMinutes() {
        if (this.estimatedMinutes == null) {
            this.applicationMinutes = hasApplication(this.serviceItems) ? occupiedMinutes(this.serviceItems) : null;
            this.finishingMinutes = noneIfZero(finishingMinutes(this.serviceItems));
            this.estimatedMinutes = this.serviceItems == null ? 0 :
                    this.serviceItems.stream()
                            .filter(Objects::nonNull)
                            .mapToInt(item -> item.getEstimatedMinutes() != null ?
                                    item.getEstimatedMinutes() : 0)
                            .sum();
        }
    }

    private static Integer noneIfZero(int minutes) {
        return minutes > 0 ? minutes : null;
    }

    public static int finishingMinutes(List<ServiceItem> items) {
        return items == null ? 0 : items.stream().filter(Objects::nonNull)
                .mapToInt(i -> i.getFinishingMinutes() != null ? i.getFinishingMinutes() : 0)
                .sum();
    }

    private static boolean hasApplication(List<ServiceItem> items) {
        return items != null && items.stream().filter(Objects::nonNull).anyMatch(i -> i.getApplicationMinutes() != null);
    }

    /** A aplicacao dos que agem mais o total dos comuns. */
    public static int occupiedMinutes(List<ServiceItem> items) {
        return items == null ? 0 : items.stream().filter(Objects::nonNull)
                .mapToInt(ServiceItem::getOccupiedMinutes)
                .sum();
    }

    protected void calculateTotalValue() {
        if (this.serviceItems != null && !this.serviceItems.isEmpty()) {
            this.totalValue = this.serviceItems.stream()
                    .filter(Objects::nonNull)
                    .map(ServiceItem::getPrice)
                    .filter(price -> price != null && price.compareTo(BigDecimal.ZERO) > 0)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            if (this.totalValue.compareTo(BigDecimal.ZERO) == 0) {
                throw new IllegalStateException("No service items with a valid price were found.");
            }

        } else {
            this.totalValue = BigDecimal.ZERO;
        }
    }

    @Transient
    public int getEstimatedTotalMinutes() {
        return this.estimatedMinutes != null ? this.estimatedMinutes : 0;
    }

    @Transient
    public int getFinishingTotalMinutes() {
        return this.finishingMinutes != null ? this.finishingMinutes : 0;
    }

    /** Tudo o que toma do profissional: a aplicacao (ou o total no servico comum) mais a finalizacao. */
    @Transient
    public int getHandsOnMinutes() {
        return getOccupiedMinutes() + getFinishingTotalMinutes();
    }

    /** O tempo agindo combinado: o total menos a aplicacao e a finalizacao; zero no servico comum. */
    @Transient
    public int getActingMinutes() {
        return Math.max(0, getEstimatedTotalMinutes() - getOccupiedMinutes() - getFinishingTotalMinutes());
    }

    /**
     * Quanto ocupa o profissional ao iniciar: a aplicacao, ou o total no servico comum (DEC-540). A finalizacao ocupa depois, quando o
     * tempo agindo acaba (DEC-555).
     */
    @Transient
    public int getOccupiedMinutes() {
        return this.applicationMinutes != null ? this.applicationMinutes : getEstimatedTotalMinutes();
    }

    /** O que o cliente paga pelo corte: o preco cheio menos o desconto do cupom, mais o adicional do encaixe. */
    @Transient
    public BigDecimal getAmountDue() {
        BigDecimal d = this.discount != null ? this.discount : BigDecimal.ZERO;
        return getTotalValue().subtract(d).max(BigDecimal.ZERO).add(getFitInExtra());
    }

    @Transient
    public BigDecimal getFitInExtra() {
        return this.fitInExtra != null ? this.fitInExtra : BigDecimal.ZERO;
    }

    /** Metade do adicional do encaixe para o profissional (o centavo impar fica com o app). */
    @Transient
    public BigDecimal getFitInProfessionalShare() {
        return getFitInExtra().divide(BigDecimal.valueOf(2), 2, java.math.RoundingMode.DOWN);
    }

    @Transient
    public BigDecimal getFitInAppShare() {
        return getFitInExtra().subtract(getFitInProfessionalShare());
    }

    @Transient
    public BigDecimal getTotalValue() {
        return this.totalValue != null ? this.totalValue : BigDecimal.ZERO;
    }

    @Transient
    public int getServiceDurationInMinutes() {
        return getServiceDurationInMinutes(OffsetDateTime.now());
    }

    /**
     * Tempo de SERVICO ate {@code referenceTime}: do inicio ao fim, menos as pausas encerradas.
     * Com uma pausa em curso o servico para no instante da pausa ({@code lastPauseTime}) — o
     * tempo parado nao e servico, e o que falta nao pode diminuir enquanto ninguem e atendido.
     * O tempo agindo (DEC-539) sai do mesmo jeito: nele o profissional esta livre.
     */
    @Transient
    public int getServiceDurationInMinutes(OffsetDateTime referenceTime) {
        if (startTime == null) return 0;
        OffsetDateTime end = endTime != null ? endTime
                : lastPauseTime != null ? lastPauseTime
                : processingStartedAt != null ? processingStartedAt
                : referenceTime;
        long totalMinutes = Duration.between(startTime, end).toMinutes();
        return (int) Math.max(totalMinutes - accumulatedPausedMinutes() - getClosedProcessedMinutes(), 0);
    }

    /** Pausas encerradas mais a pausa em curso, ate {@code referenceTime}. */
    @Transient
    public int getPausedMinutes(OffsetDateTime referenceTime) {
        int openPause = lastPauseTime != null
                ? (int) Math.max(Duration.between(lastPauseTime, referenceTime).toMinutes(), 0)
                : 0;
        return accumulatedPausedMinutes() + openPause;
    }

    private int accumulatedPausedMinutes() {
        return pausedDurationInMinutes != null ? pausedDurationInMinutes : 0;
    }

    @Transient
    public int getClosedProcessedMinutes() {
        return processedMinutes != null ? processedMinutes : 0;
    }

    /** Deixa agir: o tempo de servico para aqui. */
    public void startProcessing(OffsetDateTime now, int minutes) {
        finishingStartedAt = null;
        processingStartedAt = now;
        processingEndsAt = now.plusMinutes(minutes);
        isTimerActive = false;
        status = AttendanceStatus.PROCESSING;
    }

    /** O profissional mudou o tempo de quem esta agindo (DEC-548); o inicio fica, para o tempo agindo gravado continuar certo. */
    public void changeProcessingEnd(OffsetDateTime endsAt) {
        processingEndsAt = endsAt;
    }

    /** Volta para a mao do profissional. */
    public void startReview(OffsetDateTime now) {
        closeProcessing(now);
        serviceMinutesBeforeReview = getServiceDurationInMinutes(now);
        reviewCount = (reviewCount != null ? reviewCount : 0) + 1;
        isTimerActive = true;
        status = AttendanceStatus.IN_PROGRESS;
    }

    /** Comeca a finalizacao, de quem age ou de quem esta em revisao. Nao conta como revisao. */
    public void startFinishing(OffsetDateTime now) {
        closeProcessing(now);
        serviceMinutesBeforeReview = getServiceDurationInMinutes(now);
        finishingStartedAt = now;
        isTimerActive = true;
        status = AttendanceStatus.IN_PROGRESS;
    }

    /** Soma o tempo agindo em curso, se houver. */
    public void closeProcessing(OffsetDateTime now) {
        if (processingStartedAt != null) {
            processedMinutes = getClosedProcessedMinutes()
                    + (int) Math.max(Duration.between(processingStartedAt, now).toMinutes(), 0);
            processingStartedAt = null;
            processingEndsAt = null;
        }
    }

    /** Em atendimento depois de ter agido: revisao ou finalizacao. As regras de uma por vez e do paralelo que volta valem nas duas. */
    @Transient
    public boolean isInReview() {
        return status == AttendanceStatus.IN_PROGRESS && serviceMinutesBeforeReview != null;
    }

    public void pauseTimer() {
        if (startTime != null && Boolean.TRUE.equals(isTimerActive) && getStatus() == AttendanceStatus.IN_PROGRESS) {
            lastPauseTime = OffsetDateTime.now();
            isTimerActive = false;
            status = AttendanceStatus.PAUSED;
        }
    }

    public void resumeTimer() {
        if (status == AttendanceStatus.PAUSED && Boolean.FALSE.equals(isTimerActive) && lastPauseTime != null) {
            int pauseMinutes = (int) Duration.between(lastPauseTime, OffsetDateTime.now()).toMinutes();
            pausedDurationInMinutes = (pausedDurationInMinutes != null ? pausedDurationInMinutes : 0) + Math.max(pauseMinutes, 0);
            lastPauseTime = null;
            isTimerActive = true;

            status = AttendanceStatus.IN_PROGRESS;
        }
    }

    @Transient
    public int getRemainingMinutes() {
        return getRemainingMinutes(OffsetDateTime.now());
    }

    /**
     * Parameterized version for remaining time calculations
     */
    @Transient
    public int getRemainingMinutes(OffsetDateTime referenceTime) {
        if (!hasStarted()) {
            return getOccupiedMinutes();
        }

        int serviceMinutes = getServiceDurationInMinutes(referenceTime);
        if (serviceMinutesBeforeReview != null && status != AttendanceStatus.PROCESSING) {
            // DEC-555: na revisao falta a finalizacao inteira (a segunda demao nao e reservada); so a propria finalizacao a gasta
            int done = finishingStartedAt == null ? 0 : Math.max(0, serviceMinutes - serviceMinutesBeforeReview);
            return Math.max(0, getFinishingTotalMinutes() - done);
        }
        int estimated = getOccupiedMinutes(); // With intervals / pause

        return Math.max(0, estimated - serviceMinutes);
    }

    @Transient
    public boolean hasStarted() {
        return startTime != null && (status == AttendanceStatus.IN_PROGRESS || status == AttendanceStatus.PAUSED
                || status == AttendanceStatus.PROCESSING);
    }
}