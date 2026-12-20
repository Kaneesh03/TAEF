package com.taef.server.evidence;

import com.taef.core.learning.ReliabilityConfig;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReliabilityLearningServiceTest {

    private TransactionRepository transactionRepository;
    private EvidenceRepository evidenceRepository;
    private EvidenceSourceRepository evidenceSourceRepository;
    private ReliabilityLearningService service;

    private final UUID txId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        transactionRepository = mock(TransactionRepository.class);
        evidenceRepository = mock(EvidenceRepository.class);
        evidenceSourceRepository = mock(EvidenceSourceRepository.class);

        // Alpha = 0.1, min = 0.05, max = 0.99
        service = new ReliabilityLearningService(
                transactionRepository,
                evidenceRepository,
                evidenceSourceRepository,
                new ReliabilityConfig(0.1, 0.05, 0.99)
        );
    }

    @Test
    @DisplayName("COMPLETED transaction learns once and updates correct source")
    void completedTransaction_learnsOnce() {
        TransactionEntity tx = new TransactionEntity(txId, "app_1", "order_1", TransactionState.COMPLETED, Instant.now(), Instant.now(), 0, null);
        assertThat(tx.isReliabilityLearned()).isFalse();

        when(transactionRepository.findById(txId)).thenReturn(Optional.of(tx));

        EvidenceEntity evidence = new EvidenceEntity(txId, "source_honest", ReportedState.SUCCESS, 0.80, Instant.now());
        when(evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(txId)).thenReturn(List.of(evidence));

        EvidenceSourceEntity sourceEntity = new EvidenceSourceEntity("source_honest", 0.80, Instant.now());
        when(evidenceSourceRepository.findById("source_honest")).thenReturn(Optional.of(sourceEntity));

        service.learnFromOutcome(txId);

        // 0.80 + 0.1 * (1.0 - 0.80) = 0.82
        ArgumentCaptor<EvidenceSourceEntity> sourceCaptor = ArgumentCaptor.forClass(EvidenceSourceEntity.class);
        verify(evidenceSourceRepository).save(sourceCaptor.capture());
        assertThat(sourceCaptor.getValue().getReliabilityScore()).isCloseTo(0.82, within(1e-9));

        ArgumentCaptor<TransactionEntity> txCaptor = ArgumentCaptor.forClass(TransactionEntity.class);
        verify(transactionRepository).save(txCaptor.capture());
        assertThat(txCaptor.getValue().isReliabilityLearned()).isTrue();
    }

    @Test
    @DisplayName("COMPENSATED transaction learns once and updates correct vs incorrect sources")
    void compensatedTransaction_learnsOnce_withCorrectAndIncorrectSources() {
        TransactionEntity tx = new TransactionEntity(txId, "app_1", "order_2", TransactionState.COMPENSATED, Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findById(txId)).thenReturn(Optional.of(tx));

        EvidenceEntity honestEv = new EvidenceEntity(txId, "honest_failed", ReportedState.FAILED, 0.80, Instant.now());
        EvidenceEntity faultyEv = new EvidenceEntity(txId, "faulty_success", ReportedState.SUCCESS, 0.80, Instant.now());
        when(evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(txId)).thenReturn(List.of(honestEv, faultyEv));

        EvidenceSourceEntity honestSource = new EvidenceSourceEntity("honest_failed", 0.80, Instant.now());
        EvidenceSourceEntity faultySource = new EvidenceSourceEntity("faulty_success", 0.80, Instant.now());
        when(evidenceSourceRepository.findById("honest_failed")).thenReturn(Optional.of(honestSource));
        when(evidenceSourceRepository.findById("faulty_success")).thenReturn(Optional.of(faultySource));

        service.learnFromOutcome(txId);

        // Truth = FAILED.
        // honest_failed reported FAILED (correct) -> 0.80 + 0.1*(1.0-0.80) = 0.82
        // faulty_success reported SUCCESS (incorrect) -> 0.80 + 0.1*(0.0-0.80) = 0.72
        assertThat(honestSource.getReliabilityScore()).isCloseTo(0.82, within(1e-9));
        assertThat(faultySource.getReliabilityScore()).isCloseTo(0.72, within(1e-9));
        assertThat(tx.isReliabilityLearned()).isTrue();
    }

    @Test
    @DisplayName("Second call is a complete no-op when reliability was already learned")
    void secondCall_isNoOp() {
        TransactionEntity tx = new TransactionEntity(txId, "app_1", "order_1", TransactionState.COMPLETED, Instant.now(), Instant.now(), 0, null);
        tx.setReliabilityLearned(true);

        when(transactionRepository.findById(txId)).thenReturn(Optional.of(tx));

        service.learnFromOutcome(txId);

        verify(evidenceRepository, never()).findByTransactionIdOrderByCapturedAtAsc(any());
        verify(evidenceSourceRepository, never()).findById(any());
        verify(evidenceSourceRepository, never()).save(any());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("UNKNOWN reported state is skipped without updating source reliability")
    void unknownReportedState_isSkipped() {
        TransactionEntity tx = new TransactionEntity(txId, "app_1", "order_1", TransactionState.COMPLETED, Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findById(txId)).thenReturn(Optional.of(tx));

        EvidenceEntity unknownEv = new EvidenceEntity(txId, "unknown_source", ReportedState.UNKNOWN, 0.80, Instant.now());
        when(evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(txId)).thenReturn(List.of(unknownEv));

        service.learnFromOutcome(txId);

        verify(evidenceSourceRepository, never()).findById(any());
        verify(evidenceSourceRepository, never()).save(any());
        // Transaction is still marked learned to prevent redundant processing
        verify(transactionRepository).save(tx);
        assertThat(tx.isReliabilityLearned()).isTrue();
    }

    @Test
    @DisplayName("Non-terminal state is a no-op")
    void nonTerminalState_isNoOp() {
        TransactionEntity txInDoubt = new TransactionEntity(txId, "app_1", "order_1", TransactionState.IN_DOUBT, Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findById(txId)).thenReturn(Optional.of(txInDoubt));

        service.learnFromOutcome(txId);

        verify(evidenceRepository, never()).findByTransactionIdOrderByCapturedAtAsc(any());
        verify(evidenceSourceRepository, never()).save(any());
        verify(transactionRepository, never()).save(any());
        assertThat(txInDoubt.isReliabilityLearned()).isFalse();

        TransactionEntity txRunning = new TransactionEntity(txId, "app_1", "order_1", TransactionState.RUNNING, Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findById(txId)).thenReturn(Optional.of(txRunning));

        service.learnFromOutcome(txId);
        assertThat(txRunning.isReliabilityLearned()).isFalse();
    }

    @Test
    @DisplayName("Only latest evidence per source is used when multiple evidence rows exist")
    void onlyLatestEvidencePerSource_isUsed() {
        TransactionEntity tx = new TransactionEntity(txId, "app_1", "order_1", TransactionState.COMPLETED, Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findById(txId)).thenReturn(Optional.of(tx));

        Instant t1 = Instant.now().minus(10, ChronoUnit.SECONDS);
        Instant t2 = Instant.now();

        // Older observation was FAILED (wrong), but newer observation was SUCCESS (correct)
        EvidenceEntity olderWrongEv = new EvidenceEntity(txId, "source_flaky", ReportedState.FAILED, 0.80, t1);
        EvidenceEntity newerCorrectEv = new EvidenceEntity(txId, "source_flaky", ReportedState.SUCCESS, 0.80, t2);

        when(evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(txId)).thenReturn(List.of(olderWrongEv, newerCorrectEv));

        EvidenceSourceEntity sourceEntity = new EvidenceSourceEntity("source_flaky", 0.80, t1);
        when(evidenceSourceRepository.findById("source_flaky")).thenReturn(Optional.of(sourceEntity));

        service.learnFromOutcome(txId);

        // Since latest report was SUCCESS and truth is SUCCESS, it was correct -> 0.82
        ArgumentCaptor<EvidenceSourceEntity> sourceCaptor = ArgumentCaptor.forClass(EvidenceSourceEntity.class);
        verify(evidenceSourceRepository).save(sourceCaptor.capture());
        assertThat(sourceCaptor.getValue().getReliabilityScore()).isCloseTo(0.82, within(1e-9));
    }
}

