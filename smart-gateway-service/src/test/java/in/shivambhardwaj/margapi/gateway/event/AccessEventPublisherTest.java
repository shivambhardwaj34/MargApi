package in.shivambhardwaj.margapi.gateway.event;

import in.shivambhardwaj.margapi.gateway.dto.event.GatewayAccessEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccessEventPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void publishesSerializedAccessEventWithTenantAndRouteKey() {
        ObjectMapper objectMapper = new ObjectMapper();
        AccessEventPublisher publisher = new AccessEventPublisher(
                kafkaTemplate, objectMapper, "margapi-access-events");
        when(kafkaTemplate.send(eq("margapi-access-events"), anyString(), anyString()))
                .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));

        GatewayAccessEvent event = new GatewayAccessEvent(
                "evt-1", 7L, "orders", "Orders API", "POST", "/acme/orders",
                201, "SUCCESS", false, false, 18L, "127.0.0.1", "corr-1",
                Instant.parse("2026-12-24T06:00:00Z")
        );

        publisher.publish(event);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("margapi-access-events"), keyCaptor.capture(), payloadCaptor.capture());

        assertThat(keyCaptor.getValue()).isEqualTo("7:orders");
        assertThat(payloadCaptor.getValue()).contains("\"eventId\":\"evt-1\"");
        assertThat(payloadCaptor.getValue()).contains("\"organizationId\":7");
        assertThat(payloadCaptor.getValue()).contains("\"occurredAt\":\"2026-12-24T06:00:00Z\"");
    }

    @Test
    void usesUnmatchedKeyWhenRouteDidNotMatch() {
        AccessEventPublisher publisher = new AccessEventPublisher(
                kafkaTemplate, new ObjectMapper(), "margapi-access-events");
        when(kafkaTemplate.send(eq("margapi-access-events"), anyString(), anyString()))
                .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));

        GatewayAccessEvent event = new GatewayAccessEvent(
                "evt-2", null, null, null, "GET", "/unknown",
                404, "ROUTE_NOT_FOUND", false, false, 2L, "127.0.0.1", "corr-2",
                Instant.parse("2026-12-24T06:00:00Z")
        );

        publisher.publish(event);

        verify(kafkaTemplate).send(eq("margapi-access-events"), eq("unmatched:unknown"), anyString());
    }
}
