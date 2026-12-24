package in.shivambhardwaj.margapi.analytics.model;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Document(collection = "api_access_events")
@CompoundIndexes({
        @CompoundIndex(name = "idx_org_occurred_at", def = "{'organizationId': 1, 'occurredAt': -1}"),
        @CompoundIndex(name = "idx_org_route_occurred_at", def = "{'organizationId': 1, 'routeId': 1, 'occurredAt': -1}")
})
@Getter
@Setter
@NoArgsConstructor
public class ApiAccessEvent {

    @Id
    private String id;

    @Indexed(unique = true)
    private String eventId;

    @Indexed
    private Long organizationId;

    @Indexed
    private String routeId;

    private String routeName;
    private String method;
    private String requestPath;
    private int statusCode;
    private String outcome;
    private boolean rateLimited;
    private boolean idempotentReplay;
    private long latencyMs;
    private String clientIp;
    private String correlationId;

    @Indexed
    private Instant occurredAt;
}
