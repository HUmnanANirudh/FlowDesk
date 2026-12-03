package com.flowdesk.main;

import com.flowdesk.main.notification.NotificationClient;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Thread-safe fake: records every call and lets a test script the outcome (accept / refuse / throw). */
public class RecordingNotificationClient implements NotificationClient {

    public record Call(UUID tenantId, String recipient, String subject, String body, UUID requestId, UUID key) {
    }

    /** Decides the result of the n-th call (1-based). Default: accept everything. */
    private final AtomicReference<java.util.function.IntPredicate> behaviour = new AtomicReference<>(n -> true);
    private final List<Call> calls = new CopyOnWriteArrayList<>();

    public void reset() {
        behaviour.set(n -> true);
        calls.clear();
    }

    public void acceptWhen(java.util.function.IntPredicate byCallNumber) {
        behaviour.set(byCallNumber);
    }

    public void alwaysRefuse() {
        behaviour.set(n -> false);
    }

    public void alwaysThrow() {
        behaviour.set(n -> {
            throw new IllegalStateException("notification service down");
        });
    }

    public List<Call> calls() {
        return List.copyOf(calls);
    }

    public List<Call> callsWhere(Predicate<Call> p) {
        return calls.stream().filter(p).toList();
    }

    @Override
    public boolean send(UUID tenantId, String recipient, String subject, String body, UUID requestId, UUID key) {
        calls.add(new Call(tenantId, recipient, subject, body, requestId, key));
        return behaviour.get().test(calls.size());
    }
}
