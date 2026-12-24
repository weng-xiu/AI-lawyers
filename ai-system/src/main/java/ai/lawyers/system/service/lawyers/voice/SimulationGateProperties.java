package ai.lawyers.system.service.lawyers.voice;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * N2（语雀 7.4）：仿真评测灰度准入门禁阈值（application.yml 的 ai.simulation.gate 前缀）。
 *
 * <p>按语雀 7.4 三阶段量化门槛逐项配置化，覆盖 S1 质检离线转写（CER / 转写失败率 /
 * 转写耗时比）、S2 Copilot（法条命中率 / 工单有用率）、S3 机器人分流（意图准确率 /
 * 误拦率 / AI 显式告知率）。所有比率为 0~1 量纲，setter 钳制到 [0,1]；
 * 非有限配置按门禁方向保守回落，避免 NaN/Infinity 污染报告或意外放宽门槛。
 * 门槛只写仿真报告、不阻断任务。</p>
 *
 * <pre>
 * ai:
 *   simulation:
 *     gate:
 *       intent-accuracy: 0.85
 *       law-hit-rate: 0.70
 *       ticket-useful-rate: 0.60
 *       max-cer-rate: 0.10
 *       max-transcribe-failure-rate: 0.02
 *       max-transcribe-time-ratio: 0.10
 *       max-false-block-rate: 0.03
 *       ai-disclosure-rate: 1.0
 * </pre>
 *
 * @author ai-lawyers
 */
@Component
@ConfigurationProperties(prefix = "ai.simulation.gate")
public class SimulationGateProperties
{
    /** S3（语雀 7.4 第三阶段）：机器人意图准确率门槛，取机器人仿真用例通过率，默认 0.85 */
    private double intentAccuracy = 0.85d;

    /** S2（语雀 7.4 第二阶段）：Copilot 法条推荐命中率门槛，默认 0.70 */
    private double lawHitRate = 0.70d;

    /** S2：相似工单 Top3 有用率门槛，默认 0.60 */
    private double ticketUsefulRate = 0.60d;

    /** S1（语雀 7.4 第一阶段）：ASR 转写平均字错率（CER）上限，越低越好，默认 0.10 */
    private double maxCerRate = 0.10d;

    /** S1：转写失败率上限（失败样本/尝试转写样本），越低越好，默认 0.02 */
    private double maxTranscribeFailureRate = 0.02d;

    /** S1：单通转写耗时与音频时长之比上限（≤1/10 音频时长），越低越好，默认 0.10 */
    private double maxTranscribeTimeRatio = 0.10d;

    /** S3（语雀 7.4 第三阶段）：误拦率上限（本可机器人应答却转人工），默认 0.03 */
    private double maxFalseBlockRate = 0.03d;

    /** S3：AI 显式告知率下限（每通均须告知"AI 服务"），默认 1.0 */
    private double aiDisclosureRate = 1.0d;

    public double getIntentAccuracy()
    {
        return intentAccuracy;
    }

    public void setIntentAccuracy(double intentAccuracy)
    {
        this.intentAccuracy = clampLowerBound(intentAccuracy);
    }

    public double getLawHitRate()
    {
        return lawHitRate;
    }

    public void setLawHitRate(double lawHitRate)
    {
        this.lawHitRate = clampLowerBound(lawHitRate);
    }

    public double getTicketUsefulRate()
    {
        return ticketUsefulRate;
    }

    public void setTicketUsefulRate(double ticketUsefulRate)
    {
        this.ticketUsefulRate = clampLowerBound(ticketUsefulRate);
    }

    public double getMaxCerRate()
    {
        return maxCerRate;
    }

    public void setMaxCerRate(double maxCerRate)
    {
        this.maxCerRate = clampUpperBound(maxCerRate);
    }

    public double getMaxTranscribeFailureRate()
    {
        return maxTranscribeFailureRate;
    }

    public void setMaxTranscribeFailureRate(double maxTranscribeFailureRate)
    {
        this.maxTranscribeFailureRate = clampUpperBound(maxTranscribeFailureRate);
    }

    public double getMaxTranscribeTimeRatio()
    {
        return maxTranscribeTimeRatio;
    }

    public void setMaxTranscribeTimeRatio(double maxTranscribeTimeRatio)
    {
        this.maxTranscribeTimeRatio = clampUpperBound(maxTranscribeTimeRatio);
    }

    public double getMaxFalseBlockRate()
    {
        return maxFalseBlockRate;
    }

    public void setMaxFalseBlockRate(double maxFalseBlockRate)
    {
        this.maxFalseBlockRate = clampUpperBound(maxFalseBlockRate);
    }

    public double getAiDisclosureRate()
    {
        return aiDisclosureRate;
    }

    public void setAiDisclosureRate(double aiDisclosureRate)
    {
        this.aiDisclosureRate = clampLowerBound(aiDisclosureRate);
    }

    /** 越高越好的下限阈值：非有限值按最严格的 1 处理 */
    private static double clampLowerBound(double v)
    {
        if (!Double.isFinite(v))
        {
            return 1d;
        }
        return clampFinite(v);
    }

    /** 越低越好的上限阈值：非有限值按最严格的 0 处理 */
    private static double clampUpperBound(double v)
    {
        if (!Double.isFinite(v))
        {
            return 0d;
        }
        return clampFinite(v);
    }

    /** 有限比率钳制到 [0,1]，容错越界配置 */
    private static double clampFinite(double v)
    {
        if (v < 0d)
        {
            return 0d;
        }
        if (v > 1d)
        {
            return 1d;
        }
        return v;
    }
}
