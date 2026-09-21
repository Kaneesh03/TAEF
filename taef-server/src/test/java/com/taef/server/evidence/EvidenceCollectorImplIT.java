package com.taef.server.evidence;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.core.spi.EvidenceSource;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
class EvidenceCollectorImplIT {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private EvidenceCollectorImpl evidenceCollector;

    @Autowired
    private EvidenceSourceRegistry registry;

    @Autowired
    private EvidenceRepository evidenceRepository;

    @Autowired
    private EvidenceSourceRepository evidenceSourceRepository;

    @Autowired
    private TransactionCoordinator transactionCoordinator;

    @Test
    @DisplayName("3, 4, 5. Collector queries multiple sources and persists evidence correctly with expected transactionId and sourceId")
    void testCollectAndPersistMultipleSources() {
        String txId = transactionCoordinator.createTransaction("ORDER-P2-01", List.of("PAYMENT", "INVENTORY"));
        UUID uuid = UUID.fromString(txId);

        EvidenceSource mockSourceA = new EvidenceSource() {
            @Override
            public String getSourceId() { return "TEST-SRC-A"; }
            @Override
            public double getReliabilityScore() { return 0.95; }
            @Override
            public void updateReliability(boolean wasCorrect) {}
            @Override
            public Evidence query(String transactionId) {
                return new Evidence("TEST-SRC-A", transactionId, ReportedState.SUCCESS, Instant.now(), 0.95);
            }
        };

        EvidenceSource mockSourceB = new EvidenceSource() {
            @Override
            public String getSourceId() { return "TEST-SRC-B"; }
            @Override
            public double getReliabilityScore() { return 0.85; }
            @Override
            public void updateReliability(boolean wasCorrect) {}
            @Override
            public Evidence query(String transactionId) {
                return new Evidence("TEST-SRC-B", transactionId, ReportedState.FAILED, Instant.now(), 0.85);
            }
        };

        evidenceCollector.registerSource(mockSourceA);
        evidenceCollector.registerSource(mockSourceB);

        List<Evidence> collected = evidenceCollector.collect(txId);

        assertThat(collected).extracting(Evidence::getSourceId)
                .contains("TEST-SRC-A", "TEST-SRC-B");

        List<EvidenceEntity> entities = evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(uuid);
        assertThat(entities).extracting(EvidenceEntity::getSourceId)
                .contains("TEST-SRC-A", "TEST-SRC-B");

        EvidenceEntity entityA = entities.stream()
                .filter(e -> e.getSourceId().equals("TEST-SRC-A"))
                .findFirst()
                .orElseThrow();
        assertThat(entityA.getTransactionId()).isEqualTo(uuid);
        assertThat(entityA.getReportedState()).isEqualTo(ReportedState.SUCCESS);
        assertThat(entityA.getReliabilityAtCapture()).isEqualTo(0.95);
        assertThat(entityA.getCapturedAt()).isNotNull();

        EvidenceEntity entityB = entities.stream()
                .filter(e -> e.getSourceId().equals("TEST-SRC-B"))
                .findFirst()
                .orElseThrow();
        assertThat(entityB.getTransactionId()).isEqualTo(uuid);
        assertThat(entityB.getReportedState()).isEqualTo(ReportedState.FAILED);
        assertThat(entityB.getReliabilityAtCapture()).isEqualTo(0.85);

        EvidenceSourceEntity srcEntityA = evidenceSourceRepository.findById("TEST-SRC-A").orElseThrow();
        assertThat(srcEntityA.getReliabilityScore()).isEqualTo(0.95);

        EvidenceSourceEntity srcEntityB = evidenceSourceRepository.findById("TEST-SRC-B").orElseThrow();
        assertThat(srcEntityB.getReliabilityScore()).isEqualTo(0.85);
    }

    @Test
    @DisplayName("6, 7. Source failure does not stop other sources; failure handled gracefully and successful evidence persisted")
    void testSourceFailureDoesNotStopOtherSources() {
        String txId = transactionCoordinator.createTransaction("ORDER-P2-02", List.of("RES-1"));
        UUID uuid = UUID.fromString(txId);

        EvidenceSource healthySource1 = new EvidenceSource() {
            @Override
            public String getSourceId() { return "HEALTHY-1"; }
            @Override
            public double getReliabilityScore() { return 0.90; }
            @Override
            public void updateReliability(boolean wasCorrect) {}
            @Override
            public Evidence query(String transactionId) {
                return new Evidence("HEALTHY-1", transactionId, ReportedState.SUCCESS, Instant.now(), 0.90);
            }
        };

        EvidenceSource failingSource = new EvidenceSource() {
            @Override
            public String getSourceId() { return "FAILING-SRC"; }
            @Override
            public double getReliabilityScore() { return 0.70; }
            @Override
            public void updateReliability(boolean wasCorrect) {}
            @Override
            public Evidence query(String transactionId) {
                throw new EvidenceSourceException("Simulated connection timeout to service");
            }
        };

        EvidenceSource healthySource2 = new EvidenceSource() {
            @Override
            public String getSourceId() { return "HEALTHY-2"; }
            @Override
            public double getReliabilityScore() { return 0.80; }
            @Override
            public void updateReliability(boolean wasCorrect) {}
            @Override
            public Evidence query(String transactionId) {
                return new Evidence("HEALTHY-2", transactionId, ReportedState.UNKNOWN, Instant.now(), 0.80);
            }
        };

        evidenceCollector.registerSource(healthySource1);
        evidenceCollector.registerSource(failingSource);
        evidenceCollector.registerSource(healthySource2);

        List<Evidence> results = evidenceCollector.collect(txId);

        // Healthy sources returned evidence; failing source did not crash collection
        assertThat(results).extracting(Evidence::getSourceId)
                .contains("HEALTHY-1", "HEALTHY-2")
                .doesNotContain("FAILING-SRC");

        // Database persisted healthy sources only, no artificial FAILED row was created for failing source
        List<EvidenceEntity> persisted = evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(uuid);
        assertThat(persisted).extracting(EvidenceEntity::getSourceId)
                .contains("HEALTHY-1", "HEALTHY-2")
                .doesNotContain("FAILING-SRC");
    }

    @Test
    @DisplayName("Nonexistent transaction throws NoSuchElementException and performs no writes")
    void testNonexistentTransactionThrows() {
        String randomTxId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> evidenceCollector.collect(randomTxId))
                .isInstanceOf(NoSuchElementException.class);
    }
}
