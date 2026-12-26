package com.ospaulos.vupth.domain.attendance.repository;

import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceRepository extends JpaRepository<Attendance, UUID> {

    /**
     * Eager load of all LAZY associations needed for serialization.
     * Use this instead of findById() whenever the result will be serialized to JSON
     * (i.e. in controllers/services that return DTOs built from the entity).
     * Without JOIN FETCH, Jackson triggers LazyInitializationException after the session closes.
     */
    /**
     * codigo-de-inicio (DEC-303): por profissional, atendimentos iniciados no periodo, quantos sem codigo e quantos o cliente
     * contestou. So quem iniciou ao menos um sem codigo; sem os de teste.
     */
    @Query("""
            SELECT a.professional.id, COUNT(a),
                   SUM(CASE WHEN a.startedWithoutCode = true THEN 1 ELSE 0 END),
                   SUM(CASE WHEN a.startClientConfirmed = false THEN 1 ELSE 0 END)
            FROM Attendance a
            WHERE a.startTime >= :from AND a.startTime < :to AND a.test = false
            GROUP BY a.professional.id
            HAVING SUM(CASE WHEN a.startedWithoutCode = true THEN 1 ELSE 0 END) > 0
            """)
    List<Object[]> startWithoutCodeStats(@Param("from") java.time.OffsetDateTime from, @Param("to") java.time.OffsetDateTime to);

    /**
     * indicadores-por-periodo (Painel): os concluidos iniciados no periodo, sem os de teste:
     * {@code [cliente (nulo sem conta), profissional, inicio, fim, total, desconto, entrada, horario pedido, minutos pausados]}.
     */
    @Query("""
            SELECT c.id, a.professional.id, a.startTime, a.endTime, a.totalValue, a.discount, a.createdAt, a.desiredTime,
                   a.pausedDurationInMinutes
            FROM Attendance a LEFT JOIN a.client c
            WHERE a.status = 'FINISHED' AND a.test = false AND a.startTime >= :from AND a.startTime < :to
            """)
    List<Object[]> indicatorRows(@Param("from") OffsetDateTime from, @Param("to") OffsetDateTime to);

    /** indicadores-por-periodo: inicios de atendimentos concluidos destes clientes ate {@code until} (o retorno). */
    @Query("""
            SELECT a.client.id, a.startTime FROM Attendance a
            WHERE a.status = 'FINISHED' AND a.test = false AND a.client.id IN :clientIds
              AND a.startTime >= :from AND a.startTime < :until
            """)
    List<Object[]> finishedStartsOfClients(@Param("clientIds") java.util.Collection<UUID> clientIds,
                                           @Param("from") OffsetDateTime from, @Param("until") OffsetDateTime until);

    /** indicadores-por-periodo: marcados no periodo que nao aconteceram por falta do cliente (multa NO_SHOW), sem os de teste. */
    @Query("""
            SELECT count(a) FROM Attendance a
            WHERE a.test = false AND a.status IN ('CANCELLED', 'REMOVED')
              AND a.scheduledTime >= :from AND a.scheduledTime < :to
              AND EXISTS (SELECT 1 FROM ClientPenaltyEvent e
                           WHERE e.attendanceId = a.id AND e.type = com.ospaulos.vupth.domain.client.model.PenaltyType.NO_SHOW)
            """)
    long countNoShows(@Param("from") OffsetDateTime from, @Param("to") OffsetDateTime to);

    @Query("""
        SELECT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH p.baseUser
        LEFT JOIN FETCH a.establishment
        LEFT JOIN FETCH a.serviceItems
        WHERE a.id = :id
    """)
    Optional<Attendance> findByIdEager(@Param("id") UUID id);

    // Finds attendances with a given service item, status and creation date after a threshold
    List<Attendance> findByServiceItems_IdAndStatusAndCreatedAtAfter(
            UUID serviceItemId, AttendanceStatus status, LocalDateTime date
    );

    // Only FINISHED attendances with ONE service item for accurate average calculation
    @Query("""
        SELECT a FROM Attendance a 
        JOIN a.serviceItems s 
        WHERE s.id = :serviceItemId 
          AND a.status = :status 
          AND SIZE(a.serviceItems) = 1
        """)
    List<Attendance> findSingleServiceAttendances(UUID serviceItemId, AttendanceStatus status);

    @Query("SELECT a FROM Attendance a WHERE :serviceItem MEMBER OF a.serviceItems AND " +
            "a.status = :status AND " +
            "a.scheduledTime BETWEEN :start AND :end")
    List<Attendance> findByServiceItemsContainingAndStatusAndScheduledTimeBetween(
            @Param("serviceItem") ServiceItem serviceItem,
            @Param("status") AttendanceStatus status,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);

    List<Attendance> findByProfessionalAndStatusAndScheduledTimeBetween(
                Professional professional,
                AttendanceStatus status,
                LocalDateTime start,
                LocalDateTime end);

    @Query("""
        SELECT a FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.establishment.id = :establishmentId
          AND (
              a.scheduledTime >= :fromTime
              OR (a.startTime IS NOT NULL AND a.startTime >= :fromTime)
          )
        ORDER BY a.scheduledTime ASC
    """)
    //Ajuste: AND a.status IN ('SCHEDULED', 'IN_PROGRESS', 'WAITING')
    List<Attendance> findQueueByProfessionalAndEstablishment(
            @Param("professionalId") UUID professionalId,
            @Param("establishmentId") UUID establishmentId,
            @Param("fromTime") LocalDateTime fromTime
    );

    @Query("""
        SELECT a FROM Attendance a
        WHERE a.professional.id = :professionalId
        AND a.status = :status
        ORDER BY a.createdAt ASC
    """)
    List<Attendance> findByProfessionalAndStatus(
            @Param("professionalId") UUID professionalId,
            @Param("status") AttendanceStatus status
    );


    /**
     * Find os attendances em espera para formar a fila. Inclui SCHEDULED e LATE (item #19):
     * o cliente marcado como atrasado NAO sai da fila — apenas cai de posicao (scheduledTime
     * empurrado), entao continua aparecendo aqui, ordenado por scheduledTime.
     * SQL_SLOW da fila (09/11): so o cliente vem junto (o nome de cada linha). O profissional e a loja sao os mesmos para todas as
     * linhas (ja estao na sessao ou carregam uma vez) e os servicos carregam em lote (default_batch_fetch_size). Sem a colecao no
     * JOIN, sai o DISTINCT, que obrigava o banco a ordenar e comparar ~130 colunas por linha.
     */
    @Query("""
        SELECT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        WHERE a.professional.id = :professionalId
          AND a.establishment.id = :establishmentId
          AND a.status IN ('SCHEDULED', 'LATE')
        ORDER BY a.scheduledTime ASC
    """)
    List<Attendance> findWaitingQueueByProfessionalAndEstablishment(
            @Param("professionalId") UUID professionalId,
            @Param("establishmentId") UUID establishmentId
    );

    /**
     * Intencoes de atendimento (backlog #4 / status INTENTION) de um profissional, ordenadas pelo
     * horario pretendido. NAO fazem parte da fila viva — servem para o encaixe cronologico da
     * estimativa de uma nova intencao (sem reservar posicao) e para a visao de agenda (fatia 2).
     * JOIN FETCH evita LazyInitialization ao serializar client/serviceItems.
     */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH a.establishment
        LEFT JOIN FETCH a.serviceItems
        WHERE a.professional.id = :professionalId
          AND a.status = 'INTENTION'
        ORDER BY a.desiredTime ASC
    """)
    List<Attendance> findIntentionsByProfessional(@Param("professionalId") UUID professionalId);

    /** agenda-pelo-profissional (DEC-299): o profissional so agenda pelo cadastro quem ja foi atendido ou agendado com ele. */
    boolean existsByClient_IdAndProfessional_Id(UUID clientId, UUID professionalId);

    /** Os atendimentos mais recentes do profissional, para sugerir os nomes ja usados. */
    @Query("""
        SELECT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        WHERE a.professional.id = :professionalId
        ORDER BY a.createdAt DESC
    """)
    List<Attendance> findRecentByProfessional(@Param("professionalId") UUID professionalId,
                                              org.springframework.data.domain.Pageable pageable);

    /**
     * Intencoes de atendimento (status INTENTION) de um CLIENTE, em qualquer loja, ordenadas pelo
     * horario pretendido. Base da visao de agenda do cliente ("meus agendamentos", fatia 2) — os
     * agendamentos futuros que ainda nao entraram na fila viva. JOIN FETCH evita LazyInitialization
     * ao serializar professional/establishment/serviceItems.
     */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH a.establishment
        LEFT JOIN FETCH a.serviceItems
        WHERE a.client.id = :clientId
          AND a.status = 'INTENTION'
        ORDER BY a.desiredTime ASC
    """)
    List<Attendance> findIntentionsByClient(@Param("clientId") UUID clientId);

    /**
     * Intencoes de atendimento (status INTENTION) de TODOS os profissionais, ordenadas pelo horario
     * pretendido (menor primeiro). Base do gatilho de promocao event-driven (backlog #4, fatia 3):
     * a "cabeca" da agenda global e o primeiro elemento. Sem JOIN FETCH de colecoes — o scheduler so
     * le {@code id}/{@code desiredTime} (campos basicos), e a promocao re-carrega via {@code findByIdEager}.
     * Usar com {@code Pageable} (LIMIT 1) via {@link #findEarliestIntention()}.
     */
    @Query("""
        SELECT a FROM Attendance a
        WHERE a.status = 'INTENTION'
        ORDER BY a.desiredTime ASC
    """)
    List<Attendance> findIntentionsOrderedByDesiredTime(org.springframework.data.domain.Pageable pageable);

    /** DEC-273: os agendados (INTENTION) a partir de um instante — a varredura da trava do CPF. */
    @Query("""
        SELECT a FROM Attendance a
        WHERE a.status = 'INTENTION' AND a.desiredTime >= :from
        ORDER BY a.desiredTime ASC
    """)
    List<Attendance> findIntentionsFrom(@Param("from") java.time.OffsetDateTime from);

    /**
     * A intencao de MENOR {@code desiredTime} em todo o sistema (a "cabeca" da agenda) ou vazio se
     * nao houver nenhuma. Fonte da verdade do gatilho de promocao — o timer e apenas um palpite; a
     * cada disparo re-consulta aqui. {@code ORDER BY desiredTime LIMIT 1} = O(log n) e sempre fresco.
     */
    default Optional<Attendance> findEarliestIntention() {
        List<Attendance> earliest = findIntentionsOrderedByDesiredTime(
                org.springframework.data.domain.PageRequest.of(0, 1));
        return earliest.isEmpty() ? Optional.empty() : Optional.of(earliest.get(0));
    }

    /**
     * Fila de espera de TODOS os profissionais de um establishment (SCHEDULED + LATE),
     * ordenada por profissional e horario — usada para detectar o "proximo" de cada fila
     * (push do item de notificacoes). JOIN FETCH evita LazyInitialization ao ler client/professional.
     */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH a.establishment
        WHERE a.establishment.id = :establishmentId
          AND a.status IN ('SCHEDULED', 'LATE')
        ORDER BY a.professional.id ASC, a.scheduledTime ASC
    """)
    List<Attendance> findWaitingQueueByEstablishment(
            @Param("establishmentId") UUID establishmentId
    );

    /**
     * Filas de espera (SCHEDULED + LATE) de VARIOS profissionais de uma vez — segunda consulta do
     * resumo em lote da listagem publica (B10). Substitui uma chamada de
     * {@link #findWaitingQueueByProfessionalAndEstablishment} por loja.
     *
     * <p><b>Sem JOIN FETCH de proposito.</b> O ETA le so colunas escalares do proprio atendimento
     * ({@code estimatedMinutes}, marcas de inicio/pausa, {@code isFit}); {@code client},
     * {@code serviceItems} e companhia so existem para <b>serializar</b> o snapshot de detalhe, e
     * este caminho nao serializa atendimento nenhum — devolve dois numeros por loja.</p>
     *
     * <p>Devolve tuplas {@code [professionalId, establishmentId, attendance]} porque o resumo agrupa
     * pelo <b>par</b>: e o mesmo alcance da consulta por profissional+loja que ela substitui.
     * A ordem por {@code scheduledTime} e o que faz a fila ser fila — o calculo do ETA depende dela.</p>
     */
    @Query("""
        SELECT a.professional.id, a.establishment.id, a
        FROM Attendance a
        WHERE a.professional.id IN :professionalIds
          AND a.status IN ('SCHEDULED', 'LATE')
        ORDER BY a.scheduledTime ASC
    """)
    List<Object[]> findWaitingQueuesByProfessionalIds(
            @Param("professionalIds") java.util.Collection<UUID> professionalIds
    );

    /**
     * Atendimentos em curso (IN_PROGRESS ou PAUSED) de VARIOS profissionais — terceira consulta do
     * resumo em lote (B10). O desempate entre os dois status fica em Java, como no snapshot de
     * detalhe: IN_PROGRESS manda; PAUSED so entra na falta dele (Partner BUG7).
     *
     * <p>Tuplas {@code [professionalId, attendance]} — o corrente NAO e escopado por loja, exatamente
     * como em {@link #findCurrentAttendanceByProfessional}.</p>
     */
    @Query("""
        SELECT a.professional.id, a
        FROM Attendance a
        WHERE a.professional.id IN :professionalIds
          AND a.status IN ('IN_PROGRESS', 'PAUSED', 'PROCESSING')
    """)
    List<Object[]> findCurrentAttendancesByProfessionalIds(
            @Param("professionalIds") java.util.Collection<UUID> professionalIds
    );

    /**
     * Find o attendance atualmente em progresso — JOIN FETCH para serialização segura.
     */
    @Query("""
        SELECT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH p.baseUser
        LEFT JOIN FETCH a.establishment
        LEFT JOIN FETCH a.serviceItems
        WHERE a.professional.id = :professionalId
          AND a.status = :status
    """)
    Optional<Attendance> findCurrentAttendanceByProfessional(
            @Param("professionalId") UUID professionalId,
            @Param("status") AttendanceStatus status
    );

    /** deixar-agindo (DEC-539): quem a revisao deste atendimento pausou e ainda espera. */
    @Query("SELECT a FROM Attendance a WHERE a.pausedByReviewOf = :reviewedId AND a.status = 'PAUSED'")
    List<Attendance> findPausedByReviewOf(@Param("reviewedId") UUID reviewedId);

    /**
     * Find attendances pausados (se precisar tratar separadamente)
     */
    @Query("""
        SELECT a FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.establishment.id = :establishmentId
          AND a.status = 'PAUSED'
        ORDER BY a.scheduledTime ASC
    """)
    List<Attendance> findPausedAttendancesByProfessionalAndEstablishment(
            @Param("professionalId") UUID professionalId,
            @Param("establishmentId") UUID establishmentId
    );

    /**
     * Generic method to find attendances by a specific status
     * Useful for future flexibility
     */
    List<Attendance> findByProfessional_IdAndEstablishment_IdAndStatusOrderByScheduledTimeAsc(
            UUID professionalId,
            UUID establishmentId,
            AttendanceStatus status
    );

    /**
     * Finds attendances matching any of the given statuses
     * Useful when needing SCHEDULED + PAUSED, for example
     */
    @Query("""
        SELECT a FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.establishment.id = :establishmentId
          AND a.status IN :statuses
        ORDER BY a.scheduledTime ASC
    """)
    List<Attendance> findByProfessionalAndEstablishmentAndStatusIn(
            @Param("professionalId") UUID professionalId,
            @Param("establishmentId") UUID establishmentId,
            @Param("statuses") List<AttendanceStatus> statuses
    );

    /**
     * Verifica se existe algum attendance em progresso para o profissional
     * Useful for validations before starting a new attendance
     */
    boolean existsByProfessional_IdAndEstablishment_IdAndStatus(
            UUID professionalId,
            UUID establishmentId,
            AttendanceStatus status
    );

    boolean existsByProfessional_IdAndStatusIn(UUID professionalId, List<AttendanceStatus> statuses);

    // Apagar a conta (Partner S19) — os tres portoes do 409 ACCOUNT_DELETE_NOT_ALLOWED:
    // o titular como CLIENTE (esta na fila de alguem), e a loja dele como DONO (tem fila viva).
    // O portao do PROFISSIONAL reusa o existsByProfessional_IdAndStatusIn acima.
    boolean existsByClient_IdAndStatusIn(UUID clientId, List<AttendanceStatus> statuses);

    /** O cupom ja esta em um corte do cliente que nao foi desfeito (cancelado ou retirado devolve o cupom). */
    boolean existsByClient_IdAndCouponCampaignIdAndStatusNotIn(UUID clientId, UUID couponCampaignId,
                                                                List<AttendanceStatus> statuses);

    /** Quando o cliente concluiu e pagou o ultimo corte (zera o contador de ocorrencias, tres-faltas-pagar-adiantado). */
    @Query("""
        SELECT MAX(a.endTime) FROM Attendance a
        WHERE a.client.id = :clientId AND a.status = com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED
          AND a.paymentStatus = com.ospaulos.vupth.domain.payment.PaymentStatus.PAID
        """)
    java.time.OffsetDateTime lastPaidFinishedEnd(@Param("clientId") UUID clientId);

    /** Quantos atendimentos do cliente estao no status (a bonificacao por link vale so o primeiro concluido). */
    long countByClient_IdAndStatus(UUID clientId, AttendanceStatus status);

    /**
     * pagamento-pix: o que o cliente ainda deve — atendimentos FINALIZADOS com o pagamento em aberto
     * (quem esta na fila e nao pagou nao conta). O portao das filas e o dot do Perfil.
     */
    @Query("""
            SELECT a FROM Attendance a
            JOIN FETCH a.professional p JOIN FETCH p.baseUser
            JOIN FETCH a.establishment
            WHERE a.client.id = :clientId
              AND a.status = com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED
              AND a.paymentStatus IN (com.ospaulos.vupth.domain.payment.PaymentStatus.PENDING,
                                      com.ospaulos.vupth.domain.payment.PaymentStatus.AWAITING_CONFIRMATION)
            ORDER BY a.endTime DESC
            """)
    List<Attendance> findOpenPaymentsOfClient(@Param("clientId") UUID clientId);

    /**
     * push-pagamento-pendente (DEC-78): os atendimentos de cliente com conta, finalizados antes de {@code before}
     * e ainda com o pagamento PENDENTE — os que levam o lembrete das 10h.
     */
    @Query("""
            SELECT a FROM Attendance a
            JOIN FETCH a.client JOIN FETCH a.establishment
            WHERE a.status = com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED
              AND a.paymentStatus = com.ospaulos.vupth.domain.payment.PaymentStatus.PENDING
              AND a.endTime < :before
            """)
    List<Attendance> findPendingPaymentsFinishedBefore(@Param("before") java.time.OffsetDateTime before);

    /**
     * pagamento-pix: o dot do profissional — os que o cliente diz que pagou (em qualquer status) e os
     * finalizados ainda pendentes (o "Nao" do modal).
     */
    @Query("""
            SELECT a FROM Attendance a
            LEFT JOIN FETCH a.client c LEFT JOIN FETCH c.baseUser
            WHERE a.professional.id = :professionalId
              AND (a.paymentStatus = com.ospaulos.vupth.domain.payment.PaymentStatus.AWAITING_CONFIRMATION
                   OR (a.paymentStatus = com.ospaulos.vupth.domain.payment.PaymentStatus.PENDING
                       AND a.status = com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED))
            ORDER BY a.paymentClaimedAt DESC NULLS LAST, a.endTime DESC
            """)
    List<Attendance> findOpenPaymentsOfProfessional(@Param("professionalId") UUID professionalId);

    boolean existsByEstablishment_IdAndStatusIn(UUID establishmentId, List<AttendanceStatus> statuses);

    /** excluir-loja-com-profissionais (DEC-173): os atendimentos vivos da loja, para dizer o que impede de apagar. */
    List<Attendance> findByEstablishment_IdAndStatusIn(UUID establishmentId, List<AttendanceStatus> statuses);

    /**
     * Item #38 — invariante do duplo ingresso: este cliente ja tem atendimento OCUPADO com este
     * profissional? Chamada no {@code createAttendance}, antes de qualquer escrita.
     *
     * <p><b>Raio estreito por decisao do Andre (D1, 15/08):</b> compara pelo par cliente x
     * profissional, sobre colunas que ja sao chave estrangeira e ja estao indexadas — a consulta nao
     * sai do estabelecimento que a requisicao ja carregou. O raio largo (mesmo {@code service_type}
     * em qualquer loja) exigiria varrer os atendimentos do cliente na base inteira e cruzar com o
     * tipo de cada estabelecimento; ficou registrado no D1 como decisao separada.
     */
    boolean existsByClient_IdAndProfessional_IdAndStatusIn(
            UUID clientId,
            UUID professionalId,
            List<AttendanceStatus> statuses
    );

    // S1 fatia 3 — fila propria do profissional (ex.: SCHEDULED/LATE) para o anuncio de "fila
    // fechada" aos clientes que ja estao dentro (drenagem: eles seguem sendo atendidos).
    List<Attendance> findByProfessional_IdAndStatusInOrderByScheduledTimeAsc(
            UUID professionalId, List<AttendanceStatus> statuses);

    /**
     * Counts how many attendances are waiting in the queue (SCHEDULED + LATE, item #19).
     */
    @Query("""
        SELECT COUNT(a) FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.establishment.id = :establishmentId
          AND a.status IN ('SCHEDULED', 'LATE')
    """)
    long countWaitingQueueByProfessionalAndEstablishment(
            @Param("professionalId") UUID professionalId,
            @Param("establishmentId") UUID establishmentId
    );

    /**
     * Conta os atendimentos ATIVOS de um establishment — fila de espera (SCHEDULED, LATE)
     * mais os em curso (IN_PROGRESS, PAUSED, PROCESSING). Base do gate que impede fechar a loja com
     * cliente na fila ou em atendimento (Partner BUG6). FINISHED/CANCELLED nao contam.
     */
    @Query("""
        SELECT COUNT(a) FROM Attendance a
        WHERE a.establishment.id = :establishmentId
          AND a.status IN ('SCHEDULED', 'LATE', 'IN_PROGRESS', 'PAUSED', 'PROCESSING')
    """)
    long countActiveByEstablishment(@Param("establishmentId") UUID establishmentId);

    /**
     * Listagem filtrada do PARTNER (agenda do dia da loja/profissional).
     *
     * <p><b>Era uma consulta nativa, e isso custava caro de um jeito invisivel.</b> Consulta nativa
     * nao hidrata associacao: os {@code LEFT JOIN} que ela tinha serviam ao filtro, nunca ao
     * mapeamento, e cada atendimento voltava com {@code client}, {@code professional},
     * {@code establishment} e {@code serviceItems} preguicosos. O service compensava com um
     * {@code Hibernate.initialize(...)} por atendimento — <b>ate 5 idas ao banco por linha</b>, ou
     * ~200 consultas para um dia de 40 atendimentos. Em JPQL o {@code JOIN FETCH} traz tudo na
     * mesma consulta, e o laco de inicializacao sai junto.</p>
     *
     * <p><b>Filtro nulo = "sem filtro", e o jeito de dizer isso importa.</b> A forma obvia,
     * {@code (:id IS NULL OR a.establishment.id = :id)}, <b>nao funciona</b> — nem aqui nem na versao
     * nativa que esta consulta substituiu. O Hibernate emite o {@code IS NULL} como um placeholder
     * <b>separado</b> da comparacao, e um {@code ?} sozinho nao da ao Postgres de onde inferir tipo:
     * {@code ERRO: nao foi possivel determinar o tipo de dados do parametro $3} (SQLState 42P18).
     * Era essa a razao dos {@code CAST(... AS uuid)} da consulta nativa antiga — o CAST dava o tipo
     * na mao. Tentar reproduzir o padrao sem eles quebrou os 10 testes de listagem em 06/09.</p>
     *
     * <p>A saida e nao ter parametro solto: {@code coluna = COALESCE(:param, coluna)} mantem
     * <b>todo</b> parametro dentro de uma comparacao tipada, e nulo vira "coluna igual a ela mesma"
     * — sempre verdade, porque as tres colunas sao {@code NOT NULL}. As datas seguem o outro caminho,
     * o do {@link #findByClientFilters}: sentinelas de passado/futuro remotos montadas no service,
     * porque no limite superior o truque do COALESCE se inverteria ({@code scheduledTime <
     * scheduledTime} e sempre falso).</p>
     *
     * <p>O {@code status} tambem deixou de viajar como {@code String}: em JPQL ele e o proprio enum,
     * entao valor invalido para de virar comparacao silenciosa que nao casa com nada.</p>
     */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH p.baseUser
        LEFT JOIN FETCH a.establishment
        LEFT JOIN FETCH a.serviceItems
        WHERE a.establishment.id = COALESCE(:establishmentId, a.establishment.id)
          AND a.professional.id = COALESCE(:professionalId, a.professional.id)
          AND a.status = COALESCE(:status, a.status)
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
        ORDER BY a.scheduledTime DESC, a.id
    """)
    List<Attendance> findByFilters(
            @Param("establishmentId") UUID establishmentId,
            @Param("professionalId") UUID professionalId,
            @Param("status") AttendanceStatus status,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo
    );

    /**
     * Historico paginado (historico-rapido): os mesmos filtros do {@link #findByFilters}, mas so os
     * ids da pagina. Paginar a consulta com JOIN FETCH de colecao faria o Hibernate trazer tudo e
     * cortar em memoria — por isso a pagina sai em duas idas: ids aqui, detalhes no
     * {@link #findAllByIdsWithDetails}. O {@code a.id} no ORDER BY desempata horarios iguais, para
     * a mesma linha nao aparecer em duas paginas.
     */
    @Query(value = """
        SELECT a.id FROM Attendance a
        WHERE a.establishment.id = COALESCE(:establishmentId, a.establishment.id)
          AND a.professional.id = COALESCE(:professionalId, a.professional.id)
          AND a.status = COALESCE(:status, a.status)
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
        ORDER BY a.scheduledTime DESC, a.id
    """, countQuery = """
        SELECT COUNT(a) FROM Attendance a
        WHERE a.establishment.id = COALESCE(:establishmentId, a.establishment.id)
          AND a.professional.id = COALESCE(:professionalId, a.professional.id)
          AND a.status = COALESCE(:status, a.status)
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    Page<UUID> findIdPageByFilters(
            @Param("establishmentId") UUID establishmentId,
            @Param("professionalId") UUID professionalId,
            @Param("status") AttendanceStatus status,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo,
            Pageable pageable
    );

    /** Os detalhes da pagina de {@link #findIdPageByFilters}, na mesma ordem. */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH p.baseUser
        LEFT JOIN FETCH a.establishment
        LEFT JOIN FETCH a.serviceItems
        WHERE a.id IN :ids
        ORDER BY a.scheduledTime DESC, a.id
    """)
    List<Attendance> findAllByIdsWithDetails(@Param("ids") java.util.Collection<UUID> ids);

    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH p.baseUser
        LEFT JOIN FETCH a.establishment
        LEFT JOIN FETCH a.serviceItems
        WHERE a.client.id = :clientId
          AND (:status IS NULL OR a.status = :status)
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
        ORDER BY a.scheduledTime DESC
    """)
    List<Attendance> findByClientFilters(
            @Param("clientId") UUID clientId,
            @Param("status") AttendanceStatus status,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo
    );

    /**
     * Atendimentos FINALIZADOS de um establishment num periodo — base dos relatorios
     * agregados do owner (#4/#5). JOIN FETCH de professional + serviceItems para
     * agregacao por profissional e por tipo de servico fora da sessao.
     */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.professional p
        LEFT JOIN FETCH p.baseUser
        LEFT JOIN FETCH a.serviceItems
        WHERE a.establishment.id = :establishmentId
          AND a.status = 'FINISHED'
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Attendance> findFinishedByEstablishmentBetween(
            @Param("establishmentId") UUID establishmentId,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo
    );

    /**
     * Atendimentos FINALIZADOS de um profissional num periodo — base do relatorio
     * proprio do profissional (GET /professional/me/reports).
     */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.serviceItems
        WHERE a.professional.id = :professionalId
          AND a.status = 'FINISHED'
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Attendance> findFinishedByProfessionalBetween(
            @Param("professionalId") UUID professionalId,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo
    );

    /** O profissional ja teve fila neste intervalo? (trava da troca de modo — D9, 25/09) */
    boolean existsByProfessionalIdAndStatusInAndScheduledTimeBetween(
            UUID professionalId, java.util.Collection<com.ospaulos.vupth.domain.attendance.AttendanceStatus> statuses,
            java.time.OffsetDateTime from, java.time.OffsetDateTime to);

    /**
     * Relatorio do dono (multi-loja-do-dono): os finalizados de varias lojas de uma vez, numa ida so ao banco.
     * Sem os joins de profissional e servico — o relatorio agregado so soma valores.
     */
    @Query("""
        SELECT a FROM Attendance a
        WHERE a.establishment.id IN :establishmentIds
          AND a.status = 'FINISHED'
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Attendance> findFinishedByEstablishmentsBetween(
            @Param("establishmentIds") java.util.Collection<UUID> establishmentIds,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo);

    /** Os cancelados de varias lojas no periodo: {@code [id da loja, horario marcado]}, para contar por loja e periodo. */
    @Query("""
        SELECT a.establishment.id, a.scheduledTime FROM Attendance a
        WHERE a.establishment.id IN :establishmentIds
          AND a.status = 'CANCELLED'
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Object[]> findCancelledTimesByEstablishmentsBetween(
            @Param("establishmentIds") java.util.Collection<UUID> establishmentIds,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo);

    /**
     * Os atendimentos que nao aconteceram no periodo (DEC-83): {@code [id da loja, horario marcado, status, vezes que
     * foi removido por atraso]}. CANCELLED = o cliente cancelou; REMOVED = o profissional removeu, e, com o evento
     * NO_SHOW do atendimento, removido por atraso. Nunca o valor da multa.
     */
    @Query("""
        SELECT a.establishment.id, a.scheduledTime, a.status,
               (SELECT count(e) FROM ClientPenaltyEvent e
                 WHERE e.attendanceId = a.id AND e.type = com.ospaulos.vupth.domain.client.model.PenaltyType.NO_SHOW)
        FROM Attendance a
        WHERE a.establishment.id IN :establishmentIds
          AND a.status IN ('CANCELLED', 'REMOVED')
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Object[]> findNotRealizedByEstablishmentsBetween(
            @Param("establishmentIds") java.util.Collection<UUID> establishmentIds,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo);

    /** Os concluidos em que o cliente chegou atrasado (o profissional atendeu o seguinte): {@code [id da loja, horario marcado]}. */
    @Query("""
        SELECT a.establishment.id, a.scheduledTime
        FROM Attendance a
        WHERE a.establishment.id IN :establishmentIds
          AND a.status = 'FINISHED'
          AND EXISTS (SELECT 1 FROM ClientPenaltyEvent e
                       WHERE e.attendanceId = a.id AND e.type = com.ospaulos.vupth.domain.client.model.PenaltyType.LATE_ARRIVAL)
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Object[]> findFinishedLateByEstablishmentsBetween(
            @Param("establishmentIds") java.util.Collection<UUID> establishmentIds,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo);

    /** Como {@link #findNotRealizedByEstablishmentsBetween}, so dos atendimentos de um profissional. */
    @Query("""
        SELECT a.establishment.id, a.scheduledTime, a.status,
               (SELECT count(e) FROM ClientPenaltyEvent e
                 WHERE e.attendanceId = a.id AND e.type = com.ospaulos.vupth.domain.client.model.PenaltyType.NO_SHOW)
        FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.status IN ('CANCELLED', 'REMOVED')
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Object[]> findNotRealizedByProfessionalBetween(
            @Param("professionalId") UUID professionalId,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo);

    /** Como {@link #findFinishedLateByEstablishmentsBetween}, so dos atendimentos de um profissional. */
    @Query("""
        SELECT a.establishment.id, a.scheduledTime
        FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.status = 'FINISHED'
          AND EXISTS (SELECT 1 FROM ClientPenaltyEvent e
                       WHERE e.attendanceId = a.id AND e.type = com.ospaulos.vupth.domain.client.model.PenaltyType.LATE_ARRIVAL)
          AND a.scheduledTime >= :dateFrom
          AND a.scheduledTime < :dateTo
    """)
    List<Object[]> findFinishedLateByProfessionalBetween(
            @Param("professionalId") UUID professionalId,
            @Param("dateFrom") OffsetDateTime dateFrom,
            @Param("dateTo") OffsetDateTime dateTo);

    /**
     * encaixe-diluido (DEC-136): grava o adicional do encaixe direto pelo id. O atendimento passa por outros servicos no aceite (criado,
     * encaixado e recalculado); com o rastreio de mudancas do bytecode, um set na copia que voltou nao chegava ao banco.
     */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @Query("UPDATE Attendance a SET a.fitInExtra = :extra WHERE a.id = :id")
    int setFitInExtra(@Param("id") UUID id, @Param("extra") java.math.BigDecimal extra);

    /** DEC-191: os atendimentos vivos de um cliente (para recusar vaga no mesmo horario). */
    List<Attendance> findByClient_IdAndStatusIn(UUID clientId, List<AttendanceStatus> statuses);

    /** guardar-dados-do-painel: a posicao (1, 2, ...) do atendimento na fila de espera agora; nulo se nao esta esperando. */
    default Integer waitingPositionOf(Attendance a) {
        if (a.getProfessional() == null || a.getEstablishment() == null) {
            return null;
        }
        List<Attendance> waiting = findWaitingQueueByProfessionalAndEstablishment(a.getProfessional().getId(), a.getEstablishment().getId());
        for (int i = 0; i < waiting.size(); i++) {
            if (waiting.get(i).getId().equals(a.getId())) {
                return i + 1;
            }
        }
        return null;
    }

    /**
     * historico-relatorios-lento / SQL_SLOW da fila (09/11): o atendimento atual (IN_PROGRESS ou PAUSED) e os que estao agindo (PROCESSING) de TODOS os profissionais da
     * loja numa consulta so. O snapshot da loja (broadcast de cada mudanca da fila, assinatura do WebSocket e detalhe) fazia duas
     * consultas por profissional.
     */
    @Query("""
        SELECT DISTINCT a FROM Attendance a
        LEFT JOIN FETCH a.client c
        LEFT JOIN FETCH c.baseUser
        LEFT JOIN FETCH a.serviceItems
        WHERE a.establishment.id = :establishmentId
          AND a.status IN ('IN_PROGRESS', 'PAUSED', 'PROCESSING')
    """)
    List<Attendance> findCurrentByEstablishment(@Param("establishmentId") UUID establishmentId);

    /** conferencia-do-asaas (DEC-408): os atendimentos que o app deu por pagos pelo Asaas no periodo ({@code to} exclusivo). */
    @Query("""
        SELECT a FROM Attendance a
        WHERE a.asaasMode = :mode AND a.asaasStatus IN ('RECEIVED', 'CONFIRMED')
          AND a.paymentConfirmedAt >= :from AND a.paymentConfirmedAt < :to
    """)
    List<Attendance> findPaidByAsaas(@Param("mode") String mode, @Param("from") java.time.OffsetDateTime from,
                                     @Param("to") java.time.OffsetDateTime to);

    /**
     * Trava a linha do atendimento ate o fim da transacao (DEC-488): dois estornos ao mesmo tempo, ou o aviso do Asaas durante o
     * estorno, passam um de cada vez. Sem a trava os dois liam "ainda nao estornado", e o ultimo a gravar apagava o outro.
     */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Attendance a WHERE a.id = :id")
    Optional<Attendance> lockById(@Param("id") UUID id);
}
