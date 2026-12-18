package com.valor.workflow;

import java.time.LocalDateTime;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class AssignmentRetryScheduler {
    private final AssignmentRetryRepository retries;
    private final WorkflowService workflow;

    AssignmentRetryScheduler(AssignmentRetryRepository retries, WorkflowService workflow) {
        this.retries = retries;
        this.workflow = workflow;
    }

    @Scheduled(fixedDelayString = "${valor.assignment.retry-poll-ms:60000}")
    @Transactional
    public void processDueRetries() {
        var due = retries.due(LocalDateTime.now(), org.springframework.data.domain.PageRequest.of(0, 25));
        if (due.isEmpty()) return;
        workflow.runAutomaticAssignment();
        for (var retry : due) {
            if (retries.findByRequestId(retry.request.getId()).flatMap(r -> r.status.equals("ASSIGNED") ? java.util.Optional.of(r) : java.util.Optional.empty()).isPresent()) continue;
            retry.attempts++;
            retry.lastAttemptAt = LocalDateTime.now();
            retry.lastOutcome = "No eligible technician; automatic retry remains pending.";
            long delay = Math.min(60, 2L << Math.min(5, retry.attempts));
            retry.nextAttemptAt = LocalDateTime.now().plusMinutes(delay);
            if (retry.attempts >= 12) retry.status = "STOPPED";
            retries.save(retry);
        }
    }
}
