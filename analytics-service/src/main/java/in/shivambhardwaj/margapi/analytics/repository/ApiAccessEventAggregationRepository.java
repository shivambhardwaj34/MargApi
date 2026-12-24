package in.shivambhardwaj.margapi.analytics.repository;

import in.shivambhardwaj.margapi.analytics.dto.responseDto.AnalyticsSummaryResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.OutcomeCountResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.RouteUsageResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.StatusCodeCountResponse;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Repository
public class ApiAccessEventAggregationRepository {

    private static final String COLLECTION = "api_access_events";

    private final MongoTemplate mongoTemplate;

    public ApiAccessEventAggregationRepository(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public AnalyticsSummaryResponse summarize(Long organizationId, String routeId,
                                              Instant from, Instant to) {
        Criteria criteria = buildCriteria(organizationId, routeId, from, to);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group()
                        .count().as("totalRequests")
                        .sum(ConditionalOperators.when(Criteria.where("statusCode").gte(200).lt(400))
                                .then(1).otherwise(0)).as("successCount")
                        .sum(ConditionalOperators.when(Criteria.where("statusCode").gte(400).lt(500))
                                .then(1).otherwise(0)).as("clientErrorCount")
                        .sum(ConditionalOperators.when(Criteria.where("statusCode").gte(500))
                                .then(1).otherwise(0)).as("serverErrorCount")
                        .sum(ConditionalOperators.when(Criteria.where("rateLimited").is(true))
                                .then(1).otherwise(0)).as("rateLimitedCount")
                        .sum(ConditionalOperators.when(Criteria.where("idempotentReplay").is(true))
                                .then(1).otherwise(0)).as("idempotentReplayCount")
                        .avg("latencyMs").as("averageLatencyMs")
                        .max("latencyMs").as("maxLatencyMs")
        );

        AggregationResults<Document> results =
                mongoTemplate.aggregate(aggregation, COLLECTION, Document.class);
        Document document = results.getUniqueMappedResult();

        if (document == null) {
            return new AnalyticsSummaryResponse(from, to, organizationId, routeId,
                    0, 0, 0, 0, 0, 0, 0.0, 0, 0.0);
        }

        long totalRequests = toLong(document.get("totalRequests"));
        long successCount = toLong(document.get("successCount"));
        long clientErrorCount = toLong(document.get("clientErrorCount"));
        long serverErrorCount = toLong(document.get("serverErrorCount"));
        long rateLimitedCount = toLong(document.get("rateLimitedCount"));
        long idempotentReplayCount = toLong(document.get("idempotentReplayCount"));
        double averageLatencyMs = toDouble(document.get("averageLatencyMs"));
        long maxLatencyMs = toLong(document.get("maxLatencyMs"));
        double errorRate = totalRequests == 0
                ? 0.0
                : (double) (clientErrorCount + serverErrorCount) / (double) totalRequests;

        return new AnalyticsSummaryResponse(from, to, organizationId, routeId,
                totalRequests, successCount, clientErrorCount, serverErrorCount,
                rateLimitedCount, idempotentReplayCount, averageLatencyMs, maxLatencyMs, errorRate);
    }

    public List<RouteUsageResponse> aggregateByRoute(Long organizationId, Instant from,
                                                     Instant to, int limit) {
        Criteria criteria = buildCriteria(organizationId, null, from, to)
                .and("routeId").ne(null);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.sort(Sort.Direction.DESC, "occurredAt"),
                Aggregation.group("organizationId", "routeId")
                        .first("routeName").as("routeName")
                        .count().as("totalRequests")
                        .sum(ConditionalOperators.when(Criteria.where("statusCode").gte(400))
                                .then(1).otherwise(0)).as("errorCount")
                        .sum(ConditionalOperators.when(Criteria.where("rateLimited").is(true))
                                .then(1).otherwise(0)).as("rateLimitedCount")
                        .avg("latencyMs").as("averageLatencyMs")
                        .max("latencyMs").as("maxLatencyMs"),
                Aggregation.sort(Sort.Direction.DESC, "totalRequests"),
                Aggregation.limit(limit)
        );

        AggregationResults<Document> results =
                mongoTemplate.aggregate(aggregation, COLLECTION, Document.class);

        List<RouteUsageResponse> response = new ArrayList<RouteUsageResponse>();
        for (Document document : results.getMappedResults()) {
            Document id = document.get("_id", Document.class);
            Long orgId = id == null ? null : toNullableLong(id.get("organizationId"));
            String routeId = id == null ? null : id.getString("routeId");

            response.add(new RouteUsageResponse(
                    orgId,
                    routeId,
                    document.getString("routeName"),
                    toLong(document.get("totalRequests")),
                    toLong(document.get("errorCount")),
                    toLong(document.get("rateLimitedCount")),
                    toDouble(document.get("averageLatencyMs")),
                    toLong(document.get("maxLatencyMs"))
            ));
        }
        return response;
    }

    public List<OutcomeCountResponse> aggregateByOutcome(Long organizationId, String routeId,
                                                         Instant from, Instant to) {
        Criteria criteria = buildCriteria(organizationId, routeId, from, to);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group("outcome").count().as("count"),
                Aggregation.sort(Sort.Direction.DESC, "count")
        );

        AggregationResults<Document> results =
                mongoTemplate.aggregate(aggregation, COLLECTION, Document.class);

        List<OutcomeCountResponse> response = new ArrayList<OutcomeCountResponse>();
        for (Document document : results.getMappedResults()) {
            response.add(new OutcomeCountResponse(
                    document.getString("_id"),
                    toLong(document.get("count"))
            ));
        }
        return response;
    }

    public List<StatusCodeCountResponse> aggregateByStatusCode(Long organizationId, String routeId,
                                                               Instant from, Instant to) {
        Criteria criteria = buildCriteria(organizationId, routeId, from, to);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group("statusCode").count().as("count"),
                Aggregation.sort(Sort.Direction.ASC, "_id")
        );

        AggregationResults<Document> results =
                mongoTemplate.aggregate(aggregation, COLLECTION, Document.class);

        List<StatusCodeCountResponse> response = new ArrayList<StatusCodeCountResponse>();
        for (Document document : results.getMappedResults()) {
            response.add(new StatusCodeCountResponse(
                    toInt(document.get("_id")),
                    toLong(document.get("count"))
            ));
        }
        return response;
    }

    private Criteria buildCriteria(Long organizationId, String routeId, Instant from, Instant to) {
        Criteria criteria = Criteria.where("occurredAt").gte(from).lte(to);
        if (organizationId != null) {
            criteria = criteria.and("organizationId").is(organizationId);
        }
        if (routeId != null && !routeId.isBlank()) {
            criteria = criteria.and("routeId").is(routeId);
        }
        return criteria;
    }

    private long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private Long toNullableLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private int toInt(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private double toDouble(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }
}
