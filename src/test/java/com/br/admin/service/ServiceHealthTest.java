package com.br.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.admin.client.ServiceHealthClient.Result;
import com.br.admin.dto.ServiceHealthResponse;
import com.br.admin.entity.ServiceStatus;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("서비스 한 곳의 상태 정하기")
class ServiceHealthTest {

    private static final Instant START = Instant.parse("2027-01-04T00:00:00Z");
    private static final Result FAST = new Result(true, 40L, null);
    private static final Result LATE = new Result(true, 1_240L, null);
    private static final Result FAIL = new Result(false, null, "ConnectException");

    private final ServiceHealth health = new ServiceHealth("trade");

    @Test
    void 확인한_적이_없으면_확인_전이고_시각이_없다() {
        assertThat(health.view(START)).isEqualTo(new ServiceHealthResponse("trade", ServiceStatus.UNKNOWN, null, null, null));
    }

    @ParameterizedTest
    @CsvSource({"999, UP", "1000, SLOW"})
    void 답이_1초_이상_걸리면_느림이다(long responseMs, ServiceStatus expected) {
        checks(new Result(true, responseMs, null), new Result(true, responseMs, null));

        assertThat(at(30).status()).isEqualTo(expected);
        assertThat(at(30).responseMs()).isEqualTo(responseMs);
    }

    @Test
    void 처음_확인이_정상이면_바로_정상이다() {
        checks(FAST);

        assertThat(at(0)).isEqualTo(new ServiceHealthResponse("trade", ServiceStatus.UP, 40L, START, START));
    }

    @Test
    void 처음_확인이_실패나_느림이면_한_번_더_볼_때까지_확인_전이다() {
        checks(FAIL);
        assertThat(at(0)).isEqualTo(new ServiceHealthResponse("trade", ServiceStatus.UNKNOWN, null, START, null));

        health.record(FAIL, START.plusSeconds(30));
        assertThat(at(30).status()).isEqualTo(ServiceStatus.DOWN);
        assertThat(at(30).since()).isEqualTo(START.plusSeconds(30));
    }

    @Test
    void 한_번_실패로는_바뀌지_않고_2번_연속이면_응답_없음이다() {
        checks(FAST, FAIL, FAST, FAIL);
        assertThat(at(90).status()).isEqualTo(ServiceStatus.UP);
        assertThat(at(90).since()).isEqualTo(START);
        assertThat(at(90).responseMs()).isNull();

        health.record(FAIL, START.plusSeconds(120));
        assertThat(at(120)).isEqualTo(new ServiceHealthResponse(
            "trade", ServiceStatus.DOWN, null, START.plusSeconds(120), START.plusSeconds(120)));
    }

    @Test
    void 돌아올_때도_2번_연속이어야_정상이다() {
        checks(FAIL, FAIL, FAST);
        assertThat(at(60).status()).isEqualTo(ServiceStatus.DOWN);

        health.record(FAST, START.plusSeconds(90));
        assertThat(at(90).status()).isEqualTo(ServiceStatus.UP);
        assertThat(at(90).since()).isEqualTo(START.plusSeconds(90));
    }

    @Test
    void 느림과_실패가_번갈아_나오면_같은_것이_2번_이어질_때까지_앞_상태를_둔다() {
        checks(FAST, LATE, FAIL);
        assertThat(at(60).status()).isEqualTo(ServiceStatus.UP);
    }

    @Test
    void 마지막_확인이_90초를_넘으면_확인_전이다() {
        checks(FAST);

        assertThat(at(90).status()).isEqualTo(ServiceStatus.UP);
        assertThat(at(91)).isEqualTo(new ServiceHealthResponse(
            "trade", ServiceStatus.UNKNOWN, null, START, START.plusSeconds(90)));
    }

    @Test
    void 오래_멈춘_뒤의_첫_확인은_앞의_상태를_잇지_않는다() {
        checks(FAST, FAIL);
        health.record(FAIL, START.plusSeconds(600));
        assertThat(at(600).status()).isEqualTo(ServiceStatus.UNKNOWN);

        health.record(FAIL, START.plusSeconds(630));
        assertThat(at(630).status()).isEqualTo(ServiceStatus.DOWN);
    }

    @Test
    void 확인_전이_이어지는_동안_시작_시각은_바뀌지_않는다() {
        checks(FAST);
        Instant unknownSince = START.plusSeconds(90);
        assertThat(at(91).since()).isEqualTo(unknownSince);

        health.record(FAIL, START.plusSeconds(120));
        assertThat(at(120)).isEqualTo(new ServiceHealthResponse(
            "trade", ServiceStatus.UNKNOWN, null, START.plusSeconds(120), unknownSince));

        assertThat(at(600).since()).isEqualTo(unknownSince);
        health.record(FAIL, START.plusSeconds(600));
        assertThat(at(600).since()).isEqualTo(unknownSince);
    }

    @Test
    void 상태가_정해진_적이_없으면_오래_멈춰도_시작_시각이_없다() {
        checks(FAIL);
        assertThat(at(91)).isEqualTo(new ServiceHealthResponse("trade", ServiceStatus.UNKNOWN, null, START, null));
    }

    /** START부터 30초마다 한 번씩 */
    private void checks(Result... results) {
        for (int i = 0; i < results.length; i++) {
            health.record(results[i], START.plusSeconds(30L * i));
        }
    }

    private ServiceHealthResponse at(long seconds) {
        return health.view(START.plusSeconds(seconds));
    }
}
