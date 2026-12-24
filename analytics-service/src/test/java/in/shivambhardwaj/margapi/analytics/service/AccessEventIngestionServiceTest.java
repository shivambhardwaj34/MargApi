package in.shivambhardwaj.margapi.analytics.service;

import in.shivambhardwaj.margapi.analytics.model.ApiAccessEvent;
import in.shivambhardwaj.margapi.analytics.repository.ApiAccessEventRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccessEventIngestionServiceTest {

    @Mock
    private ApiAccessEventRepository eventRepository;

    private AccessEventIngestionService ingestionService;

    @BeforeEach
    void setUp() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        ingestionService = new AccessEventIngestionService(eventRepository, new ObjectMapper(), validator);
    }

    @Test
    void ingestsValidEventJson() {
        String payload = """
                {
                  "eventId": "evt-100",
                  "organizationId": 7,
                  "routeId": "orders-api",
                  "routeName": "Orders API",
                  "method": "POST",
                  "requestPath": "/acme/orders",
                  "statusCode": 201,
                  "outcome": "SUCCESS",
                  "rateLimited": false,
                  "idempotentReplay": true,
                  "latencyMs": 42,
                  "clientIp": "127.0.0.1",
                  "correlationId": "corr-100",
                  "occurredAt": "2026-12-24T06:00:00Z"
                }
                """;
        when(eventRepository.existsByEventId("evt-100")).thenReturn(false);

        boolean stored = ingestionService.ingestJson(payload);

        assertThat(stored).isTrue();
        ArgumentCaptor<ApiAccessEvent> captor = ArgumentCaptor.forClass(ApiAccessEvent.class);
        verify(eventRepository).save(captor.capture());
        ApiAccessEvent saved = captor.getValue();
        assertThat(saved.getEventId()).isEqualTo("evt-100");
        assertThat(saved.getOrganizationId()).isEqualTo(7L);
        assertThat(saved.getRouteId()).isEqualTo("orders-api");
        assertThat(saved.isIdempotentReplay()).isTrue();
        assertThat(saved.getLatencyMs()).isEqualTo(42L);
        assertThat(saved.getOccurredAt()).isEqualTo(Instant.parse("2026-12-24T06:00:00Z"));
    }

    @Test
    void skipsMalformedJsonAndBlankPayload() {
        assertThat(ingestionService.ingestJson("{not-json")).isFalse();
        assertThat(ingestionService.ingestJson("   ")).isFalse();
        verify(eventRepository, never()).save(any());
    }

    @Test
    void skipsInvalidPayloadMissingRequiredFields() {
        String payload = """
                {
                  "eventId": "",
                  "method": "GET",
                  "requestPath": "/acme/orders",
                  "statusCode": 200,
                  "outcome": "SUCCESS",
                  "latencyMs": -1
                }
                """;

        assertThat(ingestionService.ingestJson(payload)).isFalse();
        verify(eventRepository, never()).save(any());
    }

    @Test
    void skipsDuplicateEventId() {
        String payload = """
                {
                  "eventId": "evt-dup",
                  "method": "GET",
                  "requestPath": "/missing",
                  "statusCode": 404,
                  "outcome": "ROUTE_NOT_FOUND",
                  "latencyMs": 3,
                  "occurredAt": "2026-12-24T06:00:00Z"
                }
                """;
        when(eventRepository.existsByEventId("evt-dup")).thenReturn(true);

        assertThat(ingestionService.ingestJson(payload)).isFalse();
        verify(eventRepository, never()).save(any());
    }

    @Test
    void skipsConcurrentDuplicateKeyError() {
        String payload = """
                {
                  "eventId": "evt-race",
                  "method": "GET",
                  "requestPath": "/acme/ping",
                  "statusCode": 200,
                  "outcome": "SUCCESS",
                  "latencyMs": 5,
                  "occurredAt": "2026-12-24T06:00:00Z"
                }
                """;
        when(eventRepository.existsByEventId("evt-race")).thenReturn(false);
        when(eventRepository.save(any(ApiAccessEvent.class)))
                .thenThrow(new DuplicateKeyException("duplicate eventId"));

        assertThat(ingestionService.ingestJson(payload)).isFalse();
    }

    @Test
    void propagatesTransientMongoFailure() {
        String payload = """
                {
                  "eventId": "evt-db-down",
                  "method": "GET",
                  "requestPath": "/acme/ping",
                  "statusCode": 200,
                  "outcome": "SUCCESS",
                  "latencyMs": 5,
                  "occurredAt": "2026-12-24T06:00:00Z"
                }
                """;
        when(eventRepository.existsByEventId("evt-db-down")).thenReturn(false);
        when(eventRepository.save(any(ApiAccessEvent.class)))
                .thenThrow(new DataAccessResourceFailureException("mongo unavailable"));

        assertThatThrownBy(() -> ingestionService.ingestJson(payload))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }
}
