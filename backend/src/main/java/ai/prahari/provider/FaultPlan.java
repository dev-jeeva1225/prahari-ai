package ai.prahari.provider;

import java.util.Set;

/**
 * Faults to inject for one request, only honoured by the simulated provider. Set by trusted
 * server-side code (the demo runner and tests), never from a client header, so one visitor's
 * simulated outage cannot affect anyone else.
 *
 * @param failingProviders provider names that should fail for this request
 * @param status           HTTP status the failing provider returns
 */
public record FaultPlan(Set<String> failingProviders, int status) {

    public static final FaultPlan NONE = new FaultPlan(Set.of(), 0);

    public boolean fails(String provider) {
        return failingProviders.contains(provider);
    }
}
