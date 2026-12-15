package com.delta.bank.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Rejestruje metryki wyników transferów bankowych.
 *
 * <p>Używa licznika {@code bank.transfer.results} z etykietą {@code outcome}
 * o wartości {@code executed} lub {@code duplicate}.</p>
 */
@Component
public class TransferMetrics {

    private final Counter executedTransfers;
    private final Counter duplicateTransfers;

    // Spring dostarcza MeterRegistry, z którego tworzone są liczniki dla obu wyników.
    public TransferMetrics(MeterRegistry registry) {
        this.executedTransfers = registry.counter(
                "bank.transfer.results", "outcome", "executed"
        );
        this.duplicateTransfers = registry.counter(
                "bank.transfer.results", "outcome", "duplicate"
        );
    }

    /**
     * Rejestruje wynik transferu.
     *
     * @param executed {@code true}, jeśli transfer został wykonany;
     *                 {@code false}, jeśli był duplikatem
     */
    public void recordResult(boolean executed) {
        if (executed) {
            executedTransfers.increment();
        } else {
            duplicateTransfers.increment();
        }
    }
}