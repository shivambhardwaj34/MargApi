package in.shivambhardwaj.margapi.analytics.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class OutcomeCountResponse {

    private String outcome;
    private long count;
}
