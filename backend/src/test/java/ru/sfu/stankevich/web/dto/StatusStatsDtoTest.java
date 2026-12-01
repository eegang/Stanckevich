package ru.sfu.stankevich.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.sfu.stankevich.domain.enums.RequestStatus;

class StatusStatsDtoTest {

    @Test
    void fillsMissingStatusesWithZeroAndSerializesSnakeCase() throws Exception {
        StatusStatsDto stats =
                StatusStatsDto.fromMap(
                        Map.of(
                                RequestStatus.NEW, 2L,
                                RequestStatus.DONE, 1L));

        ObjectMapper mapper = new ObjectMapper();
        mapper.setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
        String json = mapper.writeValueAsString(stats);

        assertThat(json).contains("\"new\":2");
        assertThat(json).contains("\"in_progress\":0");
        assertThat(json).contains("\"paused\":0");
        assertThat(json).contains("\"done\":1");
    }
}
