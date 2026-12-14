package com.taef.server.recovery;

import com.taef.core.engine.RecoveryRetryPolicy;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.*;
import com.taef.server.engine.ResourceReconciliationService;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.persistence.TransactionEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

/** The database owns the delivery plan. HTTP calls run outside database transactions. */
@Service
public class RecoveryDeliveryService {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final ParticipantConfigRepository participants;
    private final ParticipantRecoveryDispatcher dispatcher;
    private final RecoveryRetryPolicy retry;
    private final ResourceReconciliationService reconciliation;
    private final TransactionCoordinator coordinator;

    public RecoveryDeliveryService(JdbcTemplate db, TransactionTemplate transactions,
            ParticipantConfigRepository participants, ParticipantRecoveryDispatcher dispatcher,
            RecoveryRetryPolicy retry, ResourceReconciliationService reconciliation, TransactionCoordinator coordinator) {
        this.db = db;
        this.transactions = transactions;
        this.participants = participants;
        this.dispatcher = dispatcher;
        this.retry = retry;
        this.reconciliation = reconciliation;
        this.coordinator = coordinator;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void prepare(TransactionEntity tx, RecoveryDecision decision) {
        UUID id = tx.getTransactionId();
        String app = tx.getAppId();
        db.update("INSERT INTO recovery_jobs(transaction_id,decision,confidence) VALUES (?,?,?)",
                id, decision.getDecision().name(), decision.getConfidence());
        // Hand outstanding leases to delivery. Do not allow expiry between ACKs.
        db.update("UPDATE resource_reservations SET expires_at=NULL WHERE transaction_id=? AND status='RESERVED'", id);
        if (db.queryForObject("SELECT count(*) FROM resource_reservations WHERE transaction_id=? AND status='EXPIRED'",
                Integer.class, id) > 0) throw new IllegalStateException("Reservation has already expired");
        for (var config : participants.findByAppId(app)) {
            if (config.getRecoveryActionPath() == null || config.getRecoveryActionPath().isBlank()) continue;
            var selected = dispatcher.resolveActionForParticipant(config, decision.getDecision());
            var action = selected.orElse(decision.getDecision() == RecoveryDecisionType.VERIFY_SUCCESS
                    ? ParticipantRecoveryAction.CONFIRM : ParticipantRecoveryAction.CANCEL);
            String key = dispatcher.buildIdempotencyKey(app, id.toString(), config.getParticipantId(), action);
            db.update("""
                    INSERT INTO recovery_actions(transaction_id,participant_id,action,idempotency_key,
                        base_url,action_path,timeout_ms,supported) VALUES (?,?,?,?,?,?,?,?)
                    """, id, config.getParticipantId(), action.name(), key, config.getBaseUrl(),
                    config.getRecoveryActionPath(), config.getTimeoutMs(), selected.isPresent());
        }
        tx.setNextRetryAt(null);
    }

    public List<UUID> due(int limit) {
        return db.queryForList("""
                SELECT transaction_id FROM recovery_jobs
                WHERE finished_at IS NULL AND due_at <= CURRENT_TIMESTAMP ORDER BY due_at LIMIT ?
                """, UUID.class, limit);
    }

    public record Outcome(TransactionState state, ReconciliationStatus reconciliation, String message,
                          double confidence) {}
    private record Claim(UUID token, int attempt, double confidence) {}
    private record Action(ParticipantConfigEntity config, ParticipantRecoveryCommand command, boolean supported) {}

    private Claim claim(UUID id) {
        UUID token = UUID.randomUUID();
        return db.query("""
                UPDATE recovery_jobs SET claim_token=?, attempts=attempts+1,
                    due_at=CURRENT_TIMESTAMP + interval '90 seconds'
                WHERE transaction_id=? AND finished_at IS NULL AND due_at<=CURRENT_TIMESTAMP
                RETURNING attempts,confidence
                """, rs -> rs.next() ? new Claim(token, rs.getInt(1), rs.getDouble(2)) : null, token, id);
    }

    private List<Action> outstanding(UUID id, String app) {
        return db.query("""
                SELECT * FROM recovery_actions WHERE transaction_id=? AND acknowledged_at IS NULL
                ORDER BY participant_id
                """, (rs, row) -> {
            String participant = rs.getString("participant_id");
            var action = ParticipantRecoveryAction.valueOf(rs.getString("action"));
            var config = new ParticipantConfigEntity(app, participant, rs.getString("base_url"), "",
                    rs.getString("action_path"), action.name(), 1, rs.getInt("timeout_ms"));
            var command = new ParticipantRecoveryCommand(app, id.toString(), participant,
                    action, rs.getString("idempotency_key"));
            return new Action(config, command, rs.getBoolean("supported"));
        }, id);
    }

    public Outcome deliver(TransactionEntity tx) {
        UUID id = tx.getTransactionId();
        Claim claim = claim(id);
        if (claim == null) return new Outcome(tx.getCurrentState(), null, "Delivery not due or already claimed", 0);
        if (claim.attempt() <= retry.getMaxAttempts()) {
            for (Action item : outstanding(id, tx.getAppId())) {
                String participant = item.command().participantId();
                // Extend ownership before each bounded remote call. Token fences late replies.
                int owned = db.update("""
                        UPDATE recovery_jobs SET due_at=CURRENT_TIMESTAMP +
                            (90 + ? * 0.002) * interval '1 second'
                        WHERE transaction_id=? AND claim_token=? AND finished_at IS NULL
                        """, item.config().getTimeoutMs(), id, claim.token());
                if (owned == 0) break;
                db.update("UPDATE recovery_actions SET attempts=attempts+1 WHERE transaction_id=? AND participant_id=?",
                        id, participant);
                var result = item.supported() ? dispatcher.executeDispatch(item.config(), item.command())
                        : ParticipantRecoveryResult.failure(participant, item.command().action(),
                                item.command().idempotencyKey(), 400, "Unsupported action");
                db.update("""
                        UPDATE recovery_actions SET last_http_status=?,
                            acknowledged_at=CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END
                        WHERE transaction_id=? AND participant_id=? AND acknowledged_at IS NULL
                          AND EXISTS (SELECT 1 FROM recovery_jobs WHERE transaction_id=? AND claim_token=?)
                        """, result.httpStatusCode(), result.success(), id, participant, id, claim.token());
            }
        }
        return transactions.execute(status -> finish(tx, claim));
    }

    private Outcome finish(TransactionEntity tx, Claim claim) {
        UUID id = tx.getTransactionId();
        var owner = db.queryForList("""
                SELECT transaction_id FROM recovery_jobs
                WHERE transaction_id=? AND claim_token=? AND finished_at IS NULL FOR UPDATE
                """, UUID.class, id, claim.token());
        if (owner.isEmpty()) return new Outcome(tx.getCurrentState(), null, "Claim expired", claim.confidence());

        int pending = db.queryForObject("""
                SELECT count(*) FROM recovery_actions WHERE transaction_id=? AND acknowledged_at IS NULL
                """, Integer.class, id);
        // One final local-only attempt covers a crash after the final ACK was persisted.
        if (pending == 0 && claim.attempt() <= retry.getMaxAttempts() + 1) {
            var result = reconciliation.reconcile(id.toString());
            if (result.status() != ReconciliationStatus.RECONCILED)
                throw new IllegalStateException("Reconciliation incomplete: " + result.message());
            close(id);
            return new Outcome(result.stateAfter(), result.status(), result.message(), claim.confidence());
        }
        if (claim.attempt() >= retry.getMaxAttempts()) {
            coordinator.transitionTo(id.toString(), TransactionState.MANUAL_ESCALATION,
                    "Recovery delivery exhausted. Outstanding actions: " + pending);
            close(id);
            return new Outcome(TransactionState.MANUAL_ESCALATION, null, "Manual review required", claim.confidence());
        }

        long delay = retry.computeBackoff(claim.attempt() - 1).toMillis();
        db.update("""
                UPDATE recovery_jobs SET claim_token=NULL, due_at=CURRENT_TIMESTAMP + ? * interval '1 millisecond'
                WHERE transaction_id=?
                """, delay, id);
        db.update("""
                UPDATE transactions SET next_retry_at=(SELECT due_at AT TIME ZONE 'UTC'
                    FROM recovery_jobs WHERE transaction_id=?) WHERE transaction_id=?
                """, id, id);
        return new Outcome(tx.getCurrentState(), null, "Awaiting " + pending + " participant acknowledgement(s)",
                claim.confidence());
    }

    private void close(UUID id) {
        db.update("UPDATE recovery_jobs SET finished_at=CURRENT_TIMESTAMP,claim_token=NULL WHERE transaction_id=?", id);
        db.update("UPDATE transactions SET next_retry_at=NULL WHERE transaction_id=?", id);
    }
}
