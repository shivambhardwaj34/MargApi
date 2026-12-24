package in.shivambhardwaj.margapi.analytics.service;

import in.shivambhardwaj.margapi.analytics.dto.event.GatewayAccessEventMessage;
import in.shivambhardwaj.margapi.analytics.model.ApiAccessEvent;
import in.shivambhardwaj.margapi.analytics.repository.ApiAccessEventRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;

@Service
public class AccessEventIngestionService {

    private static final Logger log = LoggerFactory.getLogger(AccessEventIngestionService.class);

    private final ApiAccessEventRepository eventRepository;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public AccessEventIngestionService(ApiAccessEventRepository eventRepository,
                                       ObjectMapper objectMapper,
                                       Validator validator) {
        this.eventRepository = eventRepository;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    public boolean ingestJson(String payload) {
        if (payload == null || payload.isBlank()) {
            log.warn("Ignoring blank gateway access event payload");
            return false;
        }

        GatewayAccessEventMessage message;
        try {
            message = objectMapper.readValue(payload, GatewayAccessEventMessage.class);
        } catch (JacksonException exception) {
            log.error("Ignoring malformed gateway access event JSON", exception);
            return false;
        }

        return ingest(message);
    }

    public boolean ingest(GatewayAccessEventMessage message) {
        if (message == null) {
            log.warn("Ignoring null gateway access event message");
            return false;
        }

        Set<ConstraintViolation<GatewayAccessEventMessage>> violations = validator.validate(message);
        if (!violations.isEmpty()) {
            log.warn("Ignoring invalid gateway access event {}: {} validation error(s)",
                    message.getEventId(), violations.size());
            return false;
        }

        if (eventRepository.existsByEventId(message.getEventId())) {
            log.debug("Skipping duplicate gateway access event {}", message.getEventId());
            return false;
        }

        ApiAccessEvent document = toDocument(message);
        try {
            eventRepository.save(document);
            return true;
        } catch (DuplicateKeyException exception) {
            log.debug("Skipping concurrently ingested duplicate gateway access event {}",
                    message.getEventId());
            return false;
        }
    }

    private ApiAccessEvent toDocument(GatewayAccessEventMessage message) {
        ApiAccessEvent event = new ApiAccessEvent();
        event.setEventId(message.getEventId());
        event.setOrganizationId(message.getOrganizationId());
        event.setRouteId(message.getRouteId());
        event.setRouteName(message.getRouteName());
        event.setMethod(message.getMethod());
        event.setRequestPath(message.getRequestPath());
        event.setStatusCode(message.getStatusCode());
        event.setOutcome(message.getOutcome());
        event.setRateLimited(message.isRateLimited());
        event.setIdempotentReplay(message.isIdempotentReplay());
        event.setLatencyMs(message.getLatencyMs());
        event.setClientIp(message.getClientIp());
        event.setCorrelationId(message.getCorrelationId());
        event.setOccurredAt(message.getOccurredAt());
        return event;
    }
}
