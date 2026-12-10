package ai.prahari.observability;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Pushes request summaries to open dashboards over server-sent events, per tenant.
 * Slow or closed subscribers are dropped; publishing never blocks the gateway.
 */
@Component
public class LiveEvents {

    private final Map<UUID, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public SseEmitter subscribe(UUID tenantId) {
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        Set<SseEmitter> set = subscribers.computeIfAbsent(tenantId, k -> ConcurrentHashMap.newKeySet());
        set.add(emitter);
        Runnable remove = () -> set.remove(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            emitter.send(SseEmitter.event().name("ready").data("{}", MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            remove.run();
        }
        return emitter;
    }

    public void publish(UUID tenantId, Object event) {
        Set<SseEmitter> set = subscribers.get(tenantId);
        if (set == null || set.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : set) {
            try {
                emitter.send(SseEmitter.event().name("request").data(event, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                set.remove(emitter);
            }
        }
    }
}
