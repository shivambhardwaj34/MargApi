package in.shivambhardwaj.margapi.analytics.repository;

import in.shivambhardwaj.margapi.analytics.model.ApiAccessEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import java.time.Instant;

public interface ApiAccessEventRepository extends MongoRepository<ApiAccessEvent, String> {

    boolean existsByEventId(String eventId);

    @Query("{ 'occurredAt': { $gte: ?0, $lte: ?1 } }")
    Page<ApiAccessEvent> findAllInWindow(Instant from, Instant to, Pageable pageable);

    @Query("{ 'organizationId': ?0, 'occurredAt': { $gte: ?1, $lte: ?2 } }")
    Page<ApiAccessEvent> findAllByOrganizationInWindow(Long organizationId, Instant from, Instant to, Pageable pageable);

    @Query("{ 'routeId': ?0, 'occurredAt': { $gte: ?1, $lte: ?2 } }")
    Page<ApiAccessEvent> findAllByRouteInWindow(String routeId, Instant from, Instant to, Pageable pageable);

    @Query("{ 'organizationId': ?0, 'routeId': ?1, 'occurredAt': { $gte: ?2, $lte: ?3 } }")
    Page<ApiAccessEvent> findAllByOrganizationAndRouteInWindow(Long organizationId, String routeId,
                                                               Instant from, Instant to, Pageable pageable);
}
