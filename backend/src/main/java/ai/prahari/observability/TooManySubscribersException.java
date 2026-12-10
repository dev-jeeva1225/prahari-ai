package ai.prahari.observability;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A tenant already has the maximum number of open live-event streams. Spring maps it to HTTP 429. */
public class TooManySubscribersException extends ResponseStatusException {

    public TooManySubscribersException(int limit) {
        super(HttpStatus.TOO_MANY_REQUESTS, "At most " + limit + " live dashboards per tenant. Close one and retry.");
    }
}
