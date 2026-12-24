package in.shivambhardwaj.margapi.analytics.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class StatusCodeCountResponse {

    private int statusCode;
    private long count;
}
