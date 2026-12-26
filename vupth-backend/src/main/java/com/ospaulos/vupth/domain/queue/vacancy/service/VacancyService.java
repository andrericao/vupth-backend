package com.ospaulos.vupth.domain.queue.vacancy.service;

import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.client.repository.ClientRepository;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.vacancy.exception.VacancyException;
import com.ospaulos.vupth.domain.queue.vacancy.model.*;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyNoticeRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyWatchRepository;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Vaga aberta por queda brusca (DEC-191).
 *
 * <ul>
 *   <li><b>Nasce</b> quando a queda brusca de quem subiu e avisada: o tempo livre vai da previsao nova a de antes. So abre se cabe o
 *   servico mais curto do profissional, uma por profissional por vez, e nao nasce do buraco que um aceite vindo da fila deixou (sem
 *   oferta em cadeia).</li>
 *   <li><b>Vai a</b> quem cabe: os clientes atras na fila do mesmo profissional com servico de ate o tempo livre (nao troca de fila) e os
 *   monitoramentos ativos da loja (do profissional ou de qualquer um) cujo tipo de servico o profissional faz e cabe. Aviso pelo WebSocket
 *   (app aberto) e push com jitter (os demais).</li>
 *   <li><b>Aceite atomico</b>: um UPDATE condicional decide; os outros recebem 409 VACANCY_FILLED e o aviso "vaga preenchida". Aceite
 *   repetido de quem ganhou devolve a mesma vaga, sem duplicar. Quem aceita entra no inicio da vaga e ganha os 10 min de tolerancia a
 *   partir dela.</li>
 *   <li><b>Quem subiu</b> (a origem) fica com a vaga ao dar o "ok"; se outro levar, volta para o horario de antes da queda.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class VacancyService {

    /** Depois de um aceite vindo da fila, por quanto tempo nao se abre vaga nova no mesmo profissional (o buraco so fecha). */
    static final int NO_CHAIN_MINUTES = 2;
    /** Espalha os pushes da vaga em ate este tanto, para ninguem levar so por receber primeiro. */
    static final int JITTER_MAX_MS = 3000;

    static final List<AttendanceStatus> WAITING = List.of(AttendanceStatus.SCHEDULED, AttendanceStatus.LATE);

    private final VacancyRepository vacancies;
    private final VacancyWatchRepository watches;
    private final VacancyNoticeRepository notices;
    private final AttendanceRepository attendanceRepository;
    private final ProfessionalRepository professionalRepository;
    private final ClientRepository clientRepository;
    private final ServiceItemRepository serviceItemRepository;
    private final AttendanceService attendanceService;
    private final PushNotificationPublisher pushPublisher;
    /** O publicador do WebSocket chama a fila, que chama a vaga: busca preguicosa para nao fechar o ciclo. */
    private final ObjectProvider<QueueWebSocketPublisher> wsPublisher;
    /** O fuso da loja (DEC-519). Opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository establishmentRepository;

    private ZoneId storeZone(UUID establishmentId) {
        return establishmentRepository == null ? null : establishmentRepository.findById(establishmentId)
                .map(com.ospaulos.vupth.domain.establishment.model.Establishment::zone).orElse(null);
    }

    private final ScheduledExecutorService jitter = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "vacancy-push-jitter");
        t.setDaemon(true);
        return t;
    });

    public record VacancyView(UUID id, UUID professionalId, UUID establishmentId, OffsetDateTime startsAt, OffsetDateTime endsAt,
                              long freeMinutes, VacancyStatus status, boolean mine) {}

    public record WatchView(UUID id, UUID establishmentId, UUID professionalId, ServiceItemType serviceType, OffsetDateTime until,
                            VacancyWatchStatus status, UUID groupId, String groupMode) {}

    public static final String ANY = "ANY";
    public static final String ALL = "ALL";

    // ─────────────────────────────────────────────────────────────
    // Abrir e oferecer
    // ─────────────────────────────────────────────────────────────

    /**
     * A queda brusca de {@code source} foi avisada: abre a vaga do tempo livre e a oferece. Best-effort para quem chama (o aviso da
     * queda nunca quebra por causa da vaga).
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Optional<Vacancy> openFor(Attendance source) {
        OffsetDateTime now = OffsetDateTime.now();
        if (source.getSuddenDropFrom() == null || source.getScheduledTime() == null || source.getProfessional() == null
                || source.getEstablishment() == null) {
            return Optional.empty();
        }
        UUID professionalId = source.getProfessional().getId();
        if (!vacancies.findByProfessionalIdAndStatus(professionalId, VacancyStatus.OPEN).isEmpty()
                || vacancies.existsByProfessionalIdAndFilledFromQueueTrueAndFilledAtAfter(professionalId, now.minusMinutes(NO_CHAIN_MINUTES))) {
            return Optional.empty();
        }
        Vacancy v = new Vacancy();
        v.setId(UUID.randomUUID());
        v.setProfessionalId(professionalId);
        v.setEstablishmentId(source.getEstablishment().getId());
        v.setSourceAttendanceId(source.getId());
        v.setStartsAt(source.getScheduledTime());
        v.setEndsAt(source.getSuddenDropFrom());
        v.setStatus(VacancyStatus.OPEN);
        v.setCreatedAt(now);
        int shortest = shortestService(professionalId);
        if (shortest <= 0 || v.remainingMinutes(now) < shortest) {
            return Optional.empty();
        }
        vacancies.save(v);
        offer(v, source, now);
        log.info("[Vacancy] aberta — id={} professional={} {} min (de {} a {})", v.getId(), professionalId, v.remainingMinutes(now),
                v.getStartsAt(), v.getEndsAt());
        return Optional.of(v);
    }

    private void offer(Vacancy v, Attendance source, OffsetDateTime now) {
        long free = v.remainingMinutes(now);
        List<Attendance> queue = attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(v.getProfessionalId(),
                v.getEstablishmentId());
        Set<UUID> told = new HashSet<>();
        // a origem decide pelo "ok" do aviso da queda; ela ja foi avisada e conta como oferecida
        if (source.getClient() != null) {
            notices.save(new VacancyNotice(v.getId(), source.getClient().getId(), source.getId(), null, now));
            told.add(source.getClient().getId());
        }
        boolean behind = false;
        for (Attendance a : queue) {
            if (a.getId().equals(v.getSourceAttendanceId())) {
                behind = true;
                continue;
            }
            if (!behind || a.getClient() == null || a.isIntent() || a.getOccupiedMinutes() > free
                    || !told.add(a.getClient().getId())) {
                continue;
            }
            notices.save(new VacancyNotice(v.getId(), a.getClient().getId(), a.getId(), null, now));
            tell(a.getClient().getId(), v, a.getId());
        }
        Set<UUID> inQueue = new HashSet<>();
        queue.forEach(a -> { if (a.getClient() != null) inQueue.add(a.getClient().getId()); });
        List<ServiceItem> offered = serviceItemRepository.findByProfessionalId(v.getProfessionalId());
        for (VacancyWatch w : watches.findByEstablishmentIdAndStatus(v.getEstablishmentId(), VacancyWatchStatus.ACTIVE)) {
            if (!w.activeAt(now) || (w.getProfessionalId() != null && !w.getProfessionalId().equals(v.getProfessionalId()))
                    || inQueue.contains(w.getClientId()) || !fits(offered, w.getServiceType(), free) || !told.add(w.getClientId())) {
                continue;
            }
            notices.save(new VacancyNotice(v.getId(), w.getClientId(), null, w.getId(), now));
            tell(w.getClientId(), v, null);
        }
    }

    private static boolean fits(List<ServiceItem> offered, ServiceItemType type, long free) {
        return offered.stream().anyMatch(i -> i.getServiceItemType() == type && minutes(i) <= free);
    }

    /** Quanto da vaga o servico usa: so a aplicacao, no que age (DEC-540). */
    private static int minutes(ServiceItem i) {
        return i.getOccupiedMinutes();
    }

    private int shortestService(UUID professionalId) {
        return serviceItemRepository.findByProfessionalId(professionalId).stream().mapToInt(VacancyService::minutes)
                .filter(m -> m > 0).min().orElse(0);
    }

    /** WebSocket para o app aberto, push com jitter para os demais. */
    private void tell(UUID clientId, Vacancy v, UUID attendanceId) {
        String hhmm = BusinessClock.format(v.getStartsAt(), java.time.format.DateTimeFormatter.ofPattern("HH:mm"),
                storeZone(v.getEstablishmentId()));
        QueueWebSocketPublisher ws = wsPublisher.getIfAvailable();
        if (ws != null) {
            ws.notifyClient(clientId, QueueNotification.of("VACANCY_OPEN", attendanceId, v.getEstablishmentId(),
                    "Abriu uma vaga às " + hhmm + ". Quer?"));
        }
        Map<String, Object> data = Map.of("type", "VACANCY_OPEN", "vacancyId", v.getId().toString(),
                "establishmentId", v.getEstablishmentId().toString(), "startsAt", v.getStartsAt().toString());
        long delay = ThreadLocalRandom.current().nextLong(JITTER_MAX_MS + 1L);
        jitter.schedule(() -> pushPublisher.notifyUser(clientId, "Abriu uma vaga", "Vaga às " + hhmm + ". Quem aceitar primeiro leva.",
                data), delay, TimeUnit.MILLISECONDS);
    }

    // ─────────────────────────────────────────────────────────────
    // Listar
    // ─────────────────────────────────────────────────────────────

    /** As vagas abertas oferecidas ao cliente (o modal e a lista do menu Encaixe). */
    public List<VacancyView> openForClient(UUID clientId) {
        OffsetDateTime now = OffsetDateTime.now();
        List<VacancyView> out = new ArrayList<>();
        for (VacancyNotice n : notices.findByClientId(clientId)) {
            vacancies.findById(n.getVacancyId()).filter(v -> v.getStatus() == VacancyStatus.OPEN).ifPresent(v -> {
                if (closeIfTooShort(v, now)) {
                    return;
                }
                out.add(view(v, clientId, now));
            });
        }
        return out;
    }

    public VacancyView get(UUID vacancyId, UUID clientId) {
        Vacancy v = vacancies.findById(vacancyId).orElseThrow(VacancyException::notFound);
        if (!notices.existsByVacancyIdAndClientId(vacancyId, clientId)) {
            throw VacancyException.notFound();
        }
        return view(v, clientId, OffsetDateTime.now());
    }

    private static VacancyView view(Vacancy v, UUID clientId, OffsetDateTime now) {
        return new VacancyView(v.getId(), v.getProfessionalId(), v.getEstablishmentId(), v.getStartsAt(), v.getEndsAt(),
                v.remainingMinutes(now), v.getStatus(), clientId.equals(v.getFilledByClientId()));
    }

    /** Fecha quando o tempo que sobra nao cabe nem o servico mais curto do profissional, ou quando quem subiu saiu da fila. */
    private boolean closeIfTooShort(Vacancy v, OffsetDateTime now) {
        boolean sourceGone = attendanceRepository.findById(v.getSourceAttendanceId())
                .map(a -> !WAITING.contains(a.getStatus())).orElse(true);
        if (v.getStatus() == VacancyStatus.OPEN && (sourceGone || v.remainingMinutes(now) < shortestService(v.getProfessionalId()))) {
            v.setStatus(VacancyStatus.CLOSED);
            vacancies.save(v);
            return true;
        }
        return false;
    }

    // ─────────────────────────────────────────────────────────────
    // Aceitar
    // ─────────────────────────────────────────────────────────────

    /**
     * Aceite atomico. Quem esta na fila leva o proprio atendimento para o inicio da vaga; quem monitora informa o servico
     * ({@code serviceItemId}, do profissional da vaga) e nasce um atendimento nela. Devolve o atendimento de quem levou.
     */
    public VacancyView accept(UUID vacancyId, UUID clientId, UUID serviceItemId) {
        OffsetDateTime now = OffsetDateTime.now();
        Vacancy v = vacancies.findById(vacancyId).orElseThrow(VacancyException::notFound);
        if (!notices.existsByVacancyIdAndClientId(vacancyId, clientId)) {
            throw VacancyException.notFound();
        }
        if (v.getStatus() == VacancyStatus.FILLED && clientId.equals(v.getFilledByClientId())) {
            return view(v, clientId, now); // aceite repetido: a mesma vaga, sem duplicar
        }
        if (v.getStatus() != VacancyStatus.OPEN || closeIfTooShort(v, now)) {
            throw VacancyException.filled();
        }
        long free = v.remainingMinutes(now);
        Attendance source = attendanceRepository.findById(v.getSourceAttendanceId()).orElse(null);
        Attendance mine = attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(v.getProfessionalId(),
                        v.getEstablishmentId()).stream()
                .filter(a -> a.getClient() != null && a.getClient().getId().equals(clientId)).findFirst().orElse(null);
        boolean isSource = mine != null && mine.getId().equals(v.getSourceAttendanceId());

        List<ServiceItem> items = null;
        VacancyWatch watch = null;
        if (mine == null) {
            if (serviceItemId == null) {
                throw VacancyException.invalid("Escolha o serviço.");
            }
            ServiceItem item = serviceItemRepository.findById(serviceItemId).filter(i -> !i.isRemoved())
                    .orElseThrow(() -> VacancyException.invalid("Serviço inválido."));
            if (item.getProfessional() == null || !v.getProfessionalId().equals(item.getProfessional().getId())) {
                throw VacancyException.invalid("Escolha um serviço deste profissional.");
            }
            if (minutes(item) > free) {
                throw VacancyException.doesNotFit();
            }
            watch = watches.findByClientIdAndStatusOrderByCreatedAtDesc(clientId, VacancyWatchStatus.ACTIVE).stream()
                    .filter(w -> w.getServiceType() == item.getServiceItemType()).findFirst().orElse(null);
            assertNoTimeConflict(clientId, v.getStartsAt(), v.getStartsAt().plusMinutes(item.getEstimatedMinutes() == null ? 0 : item.getEstimatedMinutes()));
            items = List.of(item);
        } else if (!isSource && mine.getOccupiedMinutes() > free) {
            throw VacancyException.doesNotFit();
        }

        if (vacancies.fill(vacancyId, clientId, now, mine != null && !isSource) == 0) {
            Vacancy again = vacancies.findById(vacancyId).orElseThrow(VacancyException::notFound);
            if (clientId.equals(again.getFilledByClientId())) {
                return view(again, clientId, now);
            }
            throw VacancyException.filled();
        }

        // o UPDATE limpou o contexto: o que vai ser alterado volta do banco (copia solta nao grava com o rastreio do bytecode)
        if (items != null) {
            items = serviceItemRepository.findAllById(items.stream().map(ServiceItem::getId).toList());
        }
        if (mine != null) {
            mine = attendanceRepository.findById(mine.getId()).orElseThrow(VacancyException::notFound);
        }
        if (source != null) {
            source = attendanceRepository.findById(source.getId()).orElse(null);
        }
        UUID attendanceId;
        if (isSource) {
            attendanceId = mine.getId(); // o "ok": fica onde subiu
        } else if (mine != null) {
            mine.setScheduledTime(v.getStartsAt().minusSeconds(1)); // entra antes da origem
            mine.setPromisedTime(v.getStartsAt()); // virou o 1o: os 10 min de tolerancia contam da vaga
            attendanceRepository.save(mine);
            sendSourceBack(source, v);
            attendanceId = mine.getId();
        } else {
            Professional pro = professionalRepository.findById(v.getProfessionalId()).orElseThrow(VacancyException::notFound);
            Client client = clientRepository.findById(clientId).orElseThrow(VacancyException::notFound);
            Attendance created = attendanceService.createScheduledFromSwapOffer(pro, pro.getEstablishment(), client, items,
                    v.getStartsAt().minusSeconds(1));
            created.setPromisedTime(v.getStartsAt());
            attendanceRepository.save(created);
            sendSourceBack(source, v);
            attendanceId = created.getId();
            fulfil(clientId, watch);
        }
        Vacancy filled = vacancies.findById(vacancyId).orElseThrow(VacancyException::notFound);
        filled.setFilledAttendanceId(attendanceId);
        vacancies.save(filled);
        tellLosers(filled, clientId);
        if (!isSource) {
            int used = mine != null ? mine.getOccupiedMinutes() : minutes(items.get(0));
            reopenRemainder(filled, source, used, now);
        }
        log.info("[Vacancy] preenchida — id={} client={} attendance={} origem={}", vacancyId, clientId, attendanceId, isSource);
        return view(filled, clientId, now);
    }

    /** A vaga foi preenchida em parte: o que sobra, se cabe o servico mais curto, vira vaga nova, oferecida pelas mesmas regras. */
    private void reopenRemainder(Vacancy filled, Attendance source, int used, OffsetDateTime now) {
        if (source == null || !WAITING.contains(source.getStatus())) {
            return;
        }
        Vacancy rest = new Vacancy();
        rest.setId(UUID.randomUUID());
        rest.setProfessionalId(filled.getProfessionalId());
        rest.setEstablishmentId(filled.getEstablishmentId());
        rest.setSourceAttendanceId(filled.getSourceAttendanceId());
        rest.setStartsAt(filled.getStartsAt().plusMinutes(used));
        rest.setEndsAt(filled.getEndsAt());
        rest.setStatus(VacancyStatus.OPEN);
        rest.setCreatedAt(now);
        int shortest = shortestService(filled.getProfessionalId());
        if (shortest <= 0 || rest.remainingMinutes(now) < shortest) {
            return;
        }
        vacancies.save(rest);
        offer(rest, source, now);
        log.info("[Vacancy] sobra reaberta — id={} {} min", rest.getId(), rest.remainingMinutes(now));
    }

    /** Outro levou: quem subiu volta ao horario de antes da queda (mantem o horario, DEC-191). */
    private void sendSourceBack(Attendance source, Vacancy v) {
        if (source != null && WAITING.contains(source.getStatus())) {
            source.setScheduledTime(v.getEndsAt());
            if (source.getSuddenDropResponse() == null) {
                source.recordSuddenDropResponse("VACANCY_TAKEN", OffsetDateTime.now()); // guardar-dados-do-painel
            }
            attendanceRepository.save(source);
        }
    }

    /**
     * O monitoramento usado vira FULFILLED; caem os outros do mesmo tipo fino (DEC-191) e, num grupo ANY ("o que vier primeiro"), os
     * outros do grupo. Num grupo ALL ("os dois") os outros seguem.
     */
    private void fulfil(UUID clientId, VacancyWatch used) {
        if (used == null) {
            return;
        }
        boolean anyGroup = used.getGroupId() != null && ANY.equals(used.getGroupMode());
        for (VacancyWatch w : watches.findByClientIdAndStatusOrderByCreatedAtDesc(clientId, VacancyWatchStatus.ACTIVE)) {
            boolean sameType = w.getServiceType() == used.getServiceType();
            boolean sameAnyGroup = anyGroup && used.getGroupId().equals(w.getGroupId());
            if (w.getId().equals(used.getId())) {
                w.setStatus(VacancyWatchStatus.FULFILLED);
            } else if (sameType || sameAnyGroup) {
                w.setStatus(VacancyWatchStatus.CANCELLED);
            } else {
                continue;
            }
            watches.save(w);
        }
    }

    /** Tipos diferentes valem os dois, mas nao no mesmo horario: o cliente nao pode estar em dois atendimentos ao mesmo tempo. */
    private void assertNoTimeConflict(UUID clientId, OffsetDateTime from, OffsetDateTime to) {
        boolean clash = attendanceRepository.findByClient_IdAndStatusIn(clientId, List.of(AttendanceStatus.SCHEDULED,
                        AttendanceStatus.LATE, AttendanceStatus.IN_PROGRESS, AttendanceStatus.PAUSED, AttendanceStatus.PROCESSING)).stream()
                .anyMatch(a -> {
                    OffsetDateTime start = a.getScheduledTime();
                    OffsetDateTime end = start == null ? null : start.plusMinutes(a.getEstimatedTotalMinutes());
                    return start != null && start.isBefore(to) && end.isAfter(from);
                });
        if (clash) {
            throw VacancyException.timeConflict();
        }
    }

    private void tellLosers(Vacancy v, UUID winner) {
        QueueWebSocketPublisher ws = wsPublisher.getIfAvailable();
        for (VacancyNotice n : notices.findByVacancyId(v.getId())) {
            if (n.getClientId().equals(winner)) {
                continue;
            }
            if (ws != null) {
                ws.notifyClient(n.getClientId(), QueueNotification.of("VACANCY_FILLED", n.getAttendanceId(), v.getEstablishmentId(),
                        "Vaga preenchida."));
            }
            pushPublisher.notifyUser(n.getClientId(), "Vaga preenchida", "Outra pessoa aceitou primeiro.",
                    Map.of("type", "VACANCY_FILLED", "vacancyId", v.getId().toString()));
        }
    }

    /** A origem deu o "ok" na queda brusca (DEC-128): fica com a vaga, se ainda aberta. */
    public void sourceAcknowledged(UUID sourceAttendanceId, UUID clientId) {
        for (Vacancy v : vacancies.findBySourceAttendanceIdAndStatus(sourceAttendanceId, VacancyStatus.OPEN)) {
            if (vacancies.fill(v.getId(), clientId, OffsetDateTime.now(), false) > 0) {
                Vacancy filled = vacancies.findById(v.getId()).orElseThrow();
                filled.setFilledAttendanceId(sourceAttendanceId);
                vacancies.save(filled);
                tellLosers(filled, clientId);
            }
        }
    }

    /** A origem saiu da fila: a vaga fecha (o tempo livre ja foi absorvido pelo recalculo). */
    public void closeForSource(UUID sourceAttendanceId) {
        for (Vacancy v : vacancies.findBySourceAttendanceIdAndStatus(sourceAttendanceId, VacancyStatus.OPEN)) {
            v.setStatus(VacancyStatus.CLOSED);
            vacancies.save(v);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Monitoramento
    // ─────────────────────────────────────────────────────────────

    /** "Avisar se abrir vaga": profissional especifico ou qualquer da loja, com o tipo de servico; vale ate o fim do expediente. */
    /**
     * 2+ servicos (DEC-191): um monitoramento por servico, num grupo com o modo da resposta a "os dois ou o que vier primeiro"
     * (ALL ou ANY). Um servico so: sem grupo.
     */
    public List<WatchView> watchGroup(UUID clientId, UUID establishmentId, UUID professionalId, List<ServiceItemType> types,
                                      String mode) {
        List<ServiceItemType> distinct = types == null ? List.of() : types.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            throw VacancyException.invalid("Escolha ao menos um serviço.");
        }
        if (distinct.size() == 1) {
            return List.of(watch(clientId, establishmentId, professionalId, distinct.get(0)));
        }
        if (!ANY.equals(mode) && !ALL.equals(mode)) {
            throw VacancyException.invalid("Com mais de um serviço, diga se quer os dois (ALL) ou o que vier primeiro (ANY).");
        }
        UUID groupId = UUID.randomUUID();
        List<WatchView> out = new ArrayList<>();
        for (ServiceItemType t : distinct) {
            WatchView v = watch(clientId, establishmentId, professionalId, t);
            VacancyWatch w = watches.findById(v.id()).orElseThrow();
            w.setGroupId(groupId);
            w.setGroupMode(mode);
            watches.save(w);
            out.add(view(w));
        }
        log.info("[Vacancy] grupo de monitoramento — client={} {} servicos modo={}", clientId, distinct.size(), mode);
        return out;
    }

    public WatchView watch(UUID clientId, UUID establishmentId, UUID professionalId, ServiceItemType type) {
        if (establishmentId == null || type == null) {
            throw VacancyException.invalid("Informe a loja e o serviço.");
        }
        clientRepository.findById(clientId).orElseThrow(VacancyException::notFound);
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime until = endOfShift(establishmentId, professionalId, now);
        if (!until.isAfter(now)) {
            throw VacancyException.invalid("O expediente de hoje já acabou.");
        }
        Optional<VacancyWatch> same = watches.findByClientIdAndStatusOrderByCreatedAtDesc(clientId, VacancyWatchStatus.ACTIVE).stream()
                .filter(w -> w.getEstablishmentId().equals(establishmentId) && Objects.equals(w.getProfessionalId(), professionalId)
                        && w.getServiceType() == type)
                .findFirst();
        if (same.isPresent()) {
            return view(same.get());
        }
        VacancyWatch w = new VacancyWatch();
        w.setId(UUID.randomUUID());
        w.setClientId(clientId);
        w.setEstablishmentId(establishmentId);
        w.setProfessionalId(professionalId);
        w.setServiceType(type);
        w.setUntil(until);
        w.setStatus(VacancyWatchStatus.ACTIVE);
        w.setCreatedAt(now);
        watches.save(w);
        log.info("[Vacancy] monitoramento — client={} loja={} profissional={} tipo={} ate {}", clientId, establishmentId,
                professionalId, type, until);
        return view(w);
    }

    public List<WatchView> myWatches(UUID clientId) {
        OffsetDateTime now = OffsetDateTime.now();
        return watches.findByClientIdAndStatusOrderByCreatedAtDesc(clientId, VacancyWatchStatus.ACTIVE).stream()
                .filter(w -> w.activeAt(now)).map(VacancyService::view).toList();
    }

    public void cancelWatch(UUID watchId, UUID clientId) {
        VacancyWatch w = watches.findById(watchId).filter(x -> x.getClientId().equals(clientId)).orElseThrow(VacancyException::notFound);
        w.setStatus(VacancyWatchStatus.CANCELLED);
        watches.save(w);
    }

    private static WatchView view(VacancyWatch w) {
        return new WatchView(w.getId(), w.getEstablishmentId(), w.getProfessionalId(), w.getServiceType(), w.getUntil(), w.getStatus(),
                w.getGroupId(), w.getGroupMode());
    }

    /** O fim do expediente de hoje: o fechamento do profissional (ou o mais tarde da loja); sem horario configurado, o fim do dia. */
    private OffsetDateTime endOfShift(UUID establishmentId, UUID professionalId, OffsetDateTime now) {
        ZoneId zone = storeZone(establishmentId);
        var today = BusinessClock.dateAt(now, zone);
        OffsetDateTime endOfDay = BusinessClock.endOfDayExclusive(today, zone).minusMinutes(1);
        if (professionalId == null) {
            return endOfDay;
        }
        return professionalRepository.findById(professionalId).map(p -> {
            var hours = p.getEffectiveHours();
            var day = hours.isConfigured() ? hours.on(today) : null;
            return day == null || day.closed() ? endOfDay : BusinessClock.at(today, day.closes(), zone);
        }).orElse(endOfDay);
    }
}
