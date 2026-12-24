package ai.lawyers.system.service.lawyers.voice;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.BiConsumer;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * 仿真门禁阈值配置单测：锁定默认门槛、[0,1] 钳制与合法值保留。
 *
 * @author ai-lawyers
 */
class SimulationGatePropertiesTest
{
    @Test
    void 默认门禁阈值与语雀S1至S3配置一致()
    {
        SimulationGateProperties props = new SimulationGateProperties();

        assertThat(props.getIntentAccuracy()).isEqualTo(0.85d);
        assertThat(props.getLawHitRate()).isEqualTo(0.70d);
        assertThat(props.getTicketUsefulRate()).isEqualTo(0.60d);
        assertThat(props.getMaxCerRate()).isEqualTo(0.10d);
        assertThat(props.getMaxTranscribeFailureRate()).isEqualTo(0.02d);
        assertThat(props.getMaxTranscribeTimeRatio()).isEqualTo(0.10d);
        assertThat(props.getMaxFalseBlockRate()).isEqualTo(0.03d);
        assertThat(props.getAiDisclosureRate()).isEqualTo(1.0d);
    }

    @Test
    void 所有比率Setter将负数钳制为0并将超过1的值钳制为1()
    {
        assertClamp(SimulationGateProperties::setIntentAccuracy, SimulationGateProperties::getIntentAccuracy);
        assertClamp(SimulationGateProperties::setLawHitRate, SimulationGateProperties::getLawHitRate);
        assertClamp(SimulationGateProperties::setTicketUsefulRate, SimulationGateProperties::getTicketUsefulRate);
        assertClamp(SimulationGateProperties::setMaxCerRate, SimulationGateProperties::getMaxCerRate);
        assertClamp(SimulationGateProperties::setMaxTranscribeFailureRate,
                SimulationGateProperties::getMaxTranscribeFailureRate);
        assertClamp(SimulationGateProperties::setMaxTranscribeTimeRatio,
                SimulationGateProperties::getMaxTranscribeTimeRatio);
        assertClamp(SimulationGateProperties::setMaxFalseBlockRate, SimulationGateProperties::getMaxFalseBlockRate);
        assertClamp(SimulationGateProperties::setAiDisclosureRate, SimulationGateProperties::getAiDisclosureRate);
    }

    @Test
    void 边界值与区间内合法值原样保留()
    {
        SimulationGateProperties props = new SimulationGateProperties();

        props.setIntentAccuracy(0d);
        props.setMaxCerRate(1d);
        props.setAiDisclosureRate(0.95d);

        assertThat(props.getIntentAccuracy()).isZero();
        assertThat(props.getMaxCerRate()).isEqualTo(1d);
        assertThat(props.getAiDisclosureRate()).isEqualTo(0.95d);
    }

    @Test
    void 非有限下限阈值按最严格满分处理()
    {
        SimulationGateProperties props = new SimulationGateProperties();

        props.setIntentAccuracy(Double.NaN);
        assertThat(props.getIntentAccuracy()).isEqualTo(1d);

        props.setLawHitRate(Double.POSITIVE_INFINITY);
        assertThat(props.getLawHitRate()).isEqualTo(1d);

        props.setAiDisclosureRate(Double.NEGATIVE_INFINITY);
        assertThat(props.getAiDisclosureRate()).isEqualTo(1d);
    }

    @Test
    void 非有限上限阈值按最严格零错误处理()
    {
        SimulationGateProperties props = new SimulationGateProperties();

        props.setMaxCerRate(Double.NaN);
        assertThat(props.getMaxCerRate()).isZero();

        props.setMaxTranscribeFailureRate(Double.POSITIVE_INFINITY);
        assertThat(props.getMaxTranscribeFailureRate()).isZero();

        props.setMaxFalseBlockRate(Double.NEGATIVE_INFINITY);
        assertThat(props.getMaxFalseBlockRate()).isZero();
    }

    private static void assertClamp(BiConsumer<SimulationGateProperties, Double> setter,
            Function<SimulationGateProperties, Double> getter)
    {
        SimulationGateProperties props = new SimulationGateProperties();

        setter.accept(props, -0.01d);
        assertThat(getter.apply(props)).isZero();

        setter.accept(props, 1.01d);
        assertThat(getter.apply(props)).isEqualTo(1d);
    }
}
