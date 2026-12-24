package in.shivambhardwaj.margapi.gateway.event;

import in.shivambhardwaj.margapi.gateway.dto.event.GatewayAccessEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class AccessEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(AccessEventPublisher.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;

    public AccessEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${gateway.kafka.access-events-topic:margapi-access-events}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
    }

    @Async
    public void publish(GatewayAccessEvent event) {
        if (event == null) {
            return;
        }

        String key = (event.getOrganizationId() == null ? "unmatched" : event.getOrganizationId())
                + ":" + (event.getRouteId() == null ? "unknown" : event.getRouteId());

        try {
            String payload = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(topic, key, payload).whenComplete((result, exception) -> {
                if (exception != null) {
                    log.error("Failed to publish gateway access event {}", event.getEventId(), exception);
                } else {
                    log.debug("Published gateway access event {}", event.getEventId());
                }
            });
        } catch (Exception exception) {
            log.error("Could not serialize or publish gateway access event {}", event.getEventId(), exception);
        }
    }
}
