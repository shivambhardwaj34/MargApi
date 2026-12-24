package in.shivambhardwaj.margapi.gateway.exception;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayErrorResponse;
import in.shivambhardwaj.margapi.gateway.service.HeaderRuleProcessor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;
import java.util.UUID;

@RestControllerAdvice
public class GatewayExceptionHandler {

    @ExceptionHandler(GatewayPolicyException.class)
    public ResponseEntity<GatewayErrorResponse> handlePolicyException(GatewayPolicyException exception,
                                                                      HttpServletRequest request) {
        String correlationId = request.getHeader(HeaderRuleProcessor.CORRELATION_ID_HEADER);
        if (correlationId == null || correlationId.trim().isEmpty()) {
            correlationId = UUID.randomUUID().toString();
        }

        GatewayErrorResponse body = new GatewayErrorResponse(
                exception.getStatus().value(),
                exception.getMessage(),
                correlationId,
                LocalDateTime.now()
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HeaderRuleProcessor.CORRELATION_ID_HEADER, correlationId);

        return ResponseEntity.status(exception.getStatus())
                .headers(headers)
                .body(body);
    }
}
