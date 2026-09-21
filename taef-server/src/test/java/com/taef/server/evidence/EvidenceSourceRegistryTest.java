package com.taef.server.evidence;

import com.taef.core.model.Evidence;
import com.taef.core.spi.EvidenceSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EvidenceSourceRegistryTest {

    private static class DummySource implements EvidenceSource {
        private final String id;
        private double reliability;

        DummySource(String id, double reliability) {
            this.id = id;
            this.reliability = reliability;
        }

        @Override
        public String getSourceId() {
            return id;
        }

        @Override
        public double getReliabilityScore() {
            return reliability;
        }

        @Override
        public void updateReliability(boolean wasCorrect) {
            this.reliability += wasCorrect ? 0.05 : -0.05;
        }

        @Override
        public Evidence query(String transactionId) {
            return null;
        }
    }

    @Test
    @DisplayName("1. Registry registers EvidenceSource implementations")
    void testRegistersEvidenceSources() {
        EvidenceSourceRegistry registry = new EvidenceSourceRegistry();
        DummySource source1 = new DummySource("SRC-1", 0.9);
        DummySource source2 = new DummySource("SRC-2", 0.8);

        registry.register(source1);
        registry.register(source2);

        assertThat(registry.size()).isEqualTo(2);
        assertThat(registry.getAllSources()).containsExactlyInAnyOrder(source1, source2);

        Optional<EvidenceSource> found = registry.findBySourceId("SRC-1");
        assertThat(found).isPresent().contains(source1);

        Optional<EvidenceSource> notFound = registry.findBySourceId("NONEXISTENT");
        assertThat(notFound).isEmpty();
    }

    @Test
    @DisplayName("2. Duplicate source IDs are rejected")
    void testRejectsDuplicateSourceIds() {
        EvidenceSourceRegistry registry = new EvidenceSourceRegistry();
        DummySource sourceA = new DummySource("PAYMENT", 0.9);
        DummySource sourceB = new DummySource("PAYMENT", 0.8);

        registry.register(sourceA);

        assertThatThrownBy(() -> registry.register(sourceB))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate source ID: PAYMENT");
    }

    @Test
    @DisplayName("Registry initializes from constructor list")
    void testConstructorInitialization() {
        DummySource source1 = new DummySource("SRC-1", 0.9);
        DummySource source2 = new DummySource("SRC-2", 0.8);

        EvidenceSourceRegistry registry = new EvidenceSourceRegistry(List.of(source1, source2));

        assertThat(registry.size()).isEqualTo(2);
        assertThat(registry.findBySourceId("SRC-1")).isPresent();
        assertThat(registry.findBySourceId("SRC-2")).isPresent();
    }

    @Test
    @DisplayName("Null or blank source ID is rejected")
    void testRejectsNullOrBlankSource() {
        EvidenceSourceRegistry registry = new EvidenceSourceRegistry();

        assertThatThrownBy(() -> registry.register(null))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> registry.register(new DummySource(null, 0.5)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> registry.register(new DummySource("", 0.5)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
