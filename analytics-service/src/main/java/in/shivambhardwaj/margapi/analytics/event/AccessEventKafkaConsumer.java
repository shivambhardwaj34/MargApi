package in.shivambhardwaj.margapi.analytics.event;

import in.shivambhardwaj.margapi.analytics.service.AccessEventIngestionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class AccessEventKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(AccessEventKafkaConsumer.class);

    private final AccessEventIngestionService ingestionService;

    public AccessEventKafkaConsumer(AccessEventIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @KafkaListener(
            topics = "${analytics.kafka.access-events-topic:margapi-access-events}",
            groupId = "${analytics.kafka.access-events-group:analytics-access-events}"
    )
    public void consume(String payload) {
        boolean stored = ingestionService.ingestJson(payload);
        if (stored) {
            log.debug("Stored gateway access event in MongoDB");
        }
    }
}
