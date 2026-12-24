package in.shivambhardwaj.margapi.gateway.model;

import lombok.Getter;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.Map;

@Getter
public class IdempotencyDecision {

    public enum State {
        PROCEED,
        ACQUIRED,
        REPLAY,
        IN_PROGRESS
    }

    private final State state;
    private final String redisKey;
    private final String requestHash;
    private final int cachedStatusCode;
    private final HttpHeaders cachedHeaders;
    private final byte[] cachedBody;

    private IdempotencyDecision(State state,
                                String redisKey,
                                String requestHash,
                                int cachedStatusCode,
                                HttpHeaders cachedHeaders,
                                byte[] cachedBody) {
        this.state = state;
        this.redisKey = redisKey;
        this.requestHash = requestHash;
        this.cachedStatusCode = cachedStatusCode;
        this.cachedHeaders = cachedHeaders;
        this.cachedBody = cachedBody;
    }

    public static IdempotencyDecision proceed() {
        return new IdempotencyDecision(State.PROCEED, null, null, 0, null, null);
    }

    public static IdempotencyDecision acquired(String redisKey, String requestHash) {
        return new IdempotencyDecision(State.ACQUIRED, redisKey, requestHash, 0, null, null);
    }

    public static IdempotencyDecision inProgress(String redisKey, String requestHash) {
        return new IdempotencyDecision(State.IN_PROGRESS, redisKey, requestHash, 0, null, null);
    }

    public static IdempotencyDecision replay(String redisKey,
                                             String requestHash,
                                             int statusCode,
                                             Map<String, List<String>> headers,
                                             byte[] body) {
        HttpHeaders httpHeaders = new HttpHeaders();
        if (headers != null) {
            headers.forEach((name, values) -> {
                if (name != null && values != null) {
                    httpHeaders.addAll(name, values);
                }
            });
        }
        return new IdempotencyDecision(State.REPLAY, redisKey, requestHash, statusCode, httpHeaders,
                body == null ? new byte[0] : body);
    }
}
