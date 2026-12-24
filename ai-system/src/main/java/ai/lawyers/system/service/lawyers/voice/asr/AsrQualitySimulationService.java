package ai.lawyers.system.service.lawyers.voice.asr;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ai.lawyers.common.utils.StringUtils;
import ai.lawyers.system.service.lawyers.voice.AsrEngine;
import ai.lawyers.system.service.lawyers.voice.SimulationGateEvaluator;
import ai.lawyers.system.service.lawyers.voice.SimulationGateProperties;

/**
 * N2（语雀 7.4 S1）：ASR 转写质量仿真评测——基于金标准集计算平均字错率（CER），
 * 并给出 S1 其余可量门槛：转写失败率、单通转写耗时比、质检报告非空。
 *
 * <p>金标准 JSON 契约（classpath:simulation/asr-golden-samples.json）：
 * <pre>
 * {"samples":[{"sampleId":"s1","name":"欠薪转写","referenceText":"人工金标准",
 *   "hypothesisText":"识别文本（可选，缺省时走音频转写）",
 *   "audioPath":"simulation/audio/s1.wav（可选）","format":"wav","sampleRate":16000,
 *   "audioDurationMs":1000（可选，缺省时从 WAV 头解析）}]}
 * </pre>
 * 双模式：条目带 hypothesisText 时纯离线算 CER（默认集/CI 走这条，零音频零网络、确定性）；
 * 缺失且有 audioPath 时读 classpath 音频调 {@link AsrEngine#transcribe} 再评测；两者皆空或
 * 引擎未装配/转写失败则该条 skipped，不影响其余样本。</p>
 *
 * <p>门禁口径（均只写报告、不阻断任务）：平均 CER ≤ maxCerRate；转写失败率 = 失败样本 /
 * 尝试转写样本 ≤ maxTranscribeFailureRate；单通耗时比 = 转写耗时 / 音频时长，取最差样本
 * ≤ maxTranscribeTimeRatio；emptyReportRate（报告为空=1，非空=0）≤ 0。无音频样本或
 * 无可用音频时长时对应项 skipped。</p>
 *
 * <p>gate 组件未注入（如纯 new 单测）时不产出 gate 块，单样本仍按默认门槛判通过。</p>
 *
 * @author ai-lawyers
 */
@Service
public class AsrQualitySimulationService
{
    private static final Logger log = LoggerFactory.getLogger(AsrQualitySimulationService.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 默认金标准集（classpath） */
    private static final String DEFAULT_CASES_RESOURCE = "simulation/asr-golden-samples.json";

    /** 未注入门禁配置时的单样本 CER 通过上限（与 SimulationGateProperties 默认值一致） */
    private static final double DEFAULT_MAX_CER_RATE = 0.10d;

    @Autowired
    private AsrCerMetric cerMetric;

    /** 音频驱动分支才需要；纯离线金标准与纯 new 单测下可为 null */
    @Autowired(required = false)
    private AsrEngine asrEngine;

    /** N2：灰度准入门禁阈值，null 时（如纯 new 单测）不产出 gate 块 */
    @Autowired(required = false)
    private SimulationGateProperties gateProperties;

    /** N2：门禁判定与报告拼装，与 gateProperties 同为可空 */
    @Autowired(required = false)
    private SimulationGateEvaluator gateEvaluator;

    /**
     * 用给定金标准集执行 ASR 质量评测。
     *
     * @param samplesJson 金标准 JSON；空则加载默认 classpath 用例
     */
    public ObjectNode run(String samplesJson)
    {
        JsonNode root;
        try
        {
            root = MAPPER.readTree(loadCases(samplesJson));
        }
        catch (Exception e)
        {
            throw new IllegalArgumentException("ASR 金标准用例集解析失败：" + e.getMessage(), e);
        }

        ObjectNode report = MAPPER.createObjectNode();
        ArrayNode details = MAPPER.createArrayNode();
        int totalSamples = 0, passedSamples = 0, failedSamples = 0, skippedSamples = 0;
        int evaluatedCount = 0;
        // N2 S1：音频转写口径——尝试次数/失败次数/可计时样本数与最差耗时比
        int transcribeAttempts = 0, transcribeFailures = 0, timedSamples = 0;
        double cerSum = 0d;
        double maxTimeRatio = 0d;
        double maxCerRate = gateProperties == null
                ? DEFAULT_MAX_CER_RATE : gateProperties.getMaxCerRate();

        JsonNode samples = root.path("samples");
        if (samples.isArray())
        {
            for (JsonNode s : samples)
            {
                totalSamples++;
                String sampleId = s.path("sampleId").asText("sample-" + totalSamples);
                String reference = s.path("referenceText").asText("");
                String hypothesis = s.path("hypothesisText").asText("");
                String audioPath = s.path("audioPath").asText("");

                ObjectNode detail = details.addObject();
                detail.put("sampleId", sampleId);
                detail.put("name", s.path("name").asText(""));

                // ① 离线文本对优先；缺失时回退音频转写
                if (StringUtils.isEmpty(hypothesis) && StringUtils.isNotEmpty(audioPath))
                {
                    transcribeAttempts++;
                    if (asrEngine == null)
                    {
                        // 引擎未装配同样视为本次转写失败：验收口径不允许"环境缺失即放过"
                        transcribeFailures++;
                        markSkipped(detail, sampleId, "未配置 hypothesisText 且 ASR 引擎未装配");
                        skippedSamples++;
                        continue;
                    }
                    try
                    {
                        byte[] audio = readResourceBytes(audioPath);
                        String format = s.path("format").asText("wav");
                        int sampleRate = s.path("sampleRate").asInt(16000);
                        long begin = System.nanoTime();
                        hypothesis = asrEngine.transcribe(audio, format, sampleRate, null);
                        long transcribeMs = (System.nanoTime() - begin) / 1_000_000L;
                        detail.put("transcribeMs", transcribeMs);
                        // N2 S1：单通转写耗时比 = 转写耗时 / 音频时长，优先取用例声明，其次解析 WAV 头
                        int durationMs = resolveAudioDurationMs(s, audio);
                        if (durationMs > 0)
                        {
                            double ratio = round3((double) transcribeMs / durationMs);
                            detail.put("audioDurationMs", durationMs);
                            detail.put("timeRatio", ratio);
                            timedSamples++;
                            maxTimeRatio = Math.max(maxTimeRatio, ratio);
                        }
                    }
                    catch (Exception e)
                    {
                        transcribeFailures++;
                        markSkipped(detail, sampleId, "音频读取或转写失败：" + e.getMessage());
                        skippedSamples++;
                        continue;
                    }
                }
                else if (StringUtils.isEmpty(hypothesis))
                {
                    markSkipped(detail, sampleId, "样本缺少 hypothesisText 与 audioPath");
                    skippedSamples++;
                    continue;
                }

                // ② 评测 CER
                AsrCerMetric.AsrCerResult result = cerMetric.score(reference, hypothesis);
                boolean passed = result.getCer() <= maxCerRate;
                detail.put("referenceText", reference);
                detail.put("hypothesisText", hypothesis == null ? "" : hypothesis);
                detail.put("editDistance", result.getEditDistance());
                detail.put("refLength", result.getRefLength());
                detail.put("cer", result.getCer());
                detail.put("passed", passed);
                detail.put("skipped", false);

                evaluatedCount++;
                cerSum += result.getCer();
                if (passed)
                {
                    passedSamples++;
                }
                else
                {
                    failedSamples++;
                }
            }
        }

        double avgCerRate = evaluatedCount == 0 ? 0d : round3(cerSum / evaluatedCount);
        double transcribeFailureRate = transcribeAttempts == 0
                ? 0d : round3((double) transcribeFailures / transcribeAttempts);
        report.put("totalSamples", totalSamples);
        report.put("passedSamples", passedSamples);
        report.put("failedSamples", failedSamples);
        report.put("skippedSamples", skippedSamples);
        report.put("samplePassRate", percent(passedSamples, totalSamples));
        report.put("avgCerRate", avgCerRate);
        // N2 S1：转写稳定性与效率口径（无音频样本时失败率 0、耗时比 0，由 gate 标记 skipped）
        report.put("transcribeAttempts", transcribeAttempts);
        report.put("transcribeFailures", transcribeFailures);
        report.put("transcribeFailureRate", transcribeFailureRate);
        report.put("timedSamples", timedSamples);
        report.put("maxTranscribeTimeRatio", round3(maxTimeRatio));
        report.set("details", details);

        // N2（语雀 7.4 S1）：CER / 空报告 / 转写失败率 / 转写耗时比四项门禁；无对应数据时 skipped
        if (gateProperties != null && gateEvaluator != null)
        {
            List<SimulationGateEvaluator.GateCheck> checks = new ArrayList<>();
            checks.add(evaluatedCount == 0
                    ? gateEvaluator.skipped("maxCerRate", "S1", "金标准集无有效评测样本")
                    : gateEvaluator.judgedMax("maxCerRate", "S1",
                            avgCerRate, gateProperties.getMaxCerRate()));
            // 质检报告不得为空：无任何有效评测样本即判失败（0 通过、1 不通过）
            checks.add(gateEvaluator.judgedMax("emptyReportRate", "S1",
                    evaluatedCount == 0 ? 1d : 0d, 0d));
            checks.add(transcribeAttempts == 0
                    ? gateEvaluator.skipped("maxTranscribeFailureRate", "S1", "无音频转写样本，无法计算转写失败率")
                    : gateEvaluator.judgedMax("maxTranscribeFailureRate", "S1",
                            transcribeFailureRate, gateProperties.getMaxTranscribeFailureRate()));
            checks.add(timedSamples == 0
                    ? gateEvaluator.skipped("maxTranscribeTimeRatio", "S1", "无可用音频时长，无法计算转写耗时比")
                    : gateEvaluator.judgedMax("maxTranscribeTimeRatio", "S1",
                            maxTimeRatio, gateProperties.getMaxTranscribeTimeRatio()));
            report.set("gate", gateEvaluator.buildGate(checks));
        }
        log.info("ASR 质量评测完成：样本 {} 条，通过 {}，跳过 {}，平均 CER={}",
                totalSamples, passedSamples, skippedSamples, avgCerRate);
        return report;
    }

    /** skipped 样本统一写节点字段 */
    private void markSkipped(ObjectNode detail, String sampleId, String reason)
    {
        detail.put("sampleId", sampleId);
        detail.put("skipped", true);
        detail.put("passed", false);
        detail.put("reason", reason);
    }

    /** 请求体为空时加载默认金标准集 */
    private String loadCases(String samplesJson) throws Exception
    {
        if (StringUtils.isNotEmpty(samplesJson))
        {
            return samplesJson;
        }
        ClassPathResource resource = new ClassPathResource(DEFAULT_CASES_RESOURCE);
        try (InputStream in = resource.getInputStream())
        {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1)
            {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        }
    }

    /** 读取 classpath 音频为字节数组 */
    private byte[] readResourceBytes(String path) throws Exception
    {
        ClassPathResource resource = new ClassPathResource(path);
        try (InputStream in = resource.getInputStream())
        {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1)
            {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    /** N2 S1：音频时长（ms）——用例显式声明优先，否则解析 WAV 头；无法确定返回 0 */
    private int resolveAudioDurationMs(JsonNode sample, byte[] audio)
    {
        int declared = sample.path("audioDurationMs").asInt(0);
        if (declared > 0)
        {
            return declared;
        }
        return wavDurationMs(audio);
    }

    /**
     * 解析标准 PCM WAV（RIFF/WAVE）时长，用于单通转写耗时比门禁。
     *
     * <p>只读 RIFF 头：取 fmt 块的 byteRate 与 data 块的声明字节数，时长 = dataSize / byteRate。
     * 非 WAV / 头不完整 / byteRate 或 dataSize 非正一律返回 0（由上层标记 skipped）。</p>
     */
    static int wavDurationMs(byte[] wav)
    {
        if (wav == null || wav.length < 44)
        {
            return 0;
        }
        if (!(wav[0] == 'R' && wav[1] == 'I' && wav[2] == 'F' && wav[3] == 'F')
                || !(wav[8] == 'W' && wav[9] == 'A' && wav[10] == 'V' && wav[11] == 'E'))
        {
            return 0;
        }
        long byteRate = 0L;
        long dataSize = -1L;
        int pos = 12;
        while (pos + 8 <= wav.length)
        {
            String chunkId = new String(wav, pos, 4, StandardCharsets.US_ASCII);
            long chunkSize = readLe32(wav, pos + 4);
            int body = pos + 8;
            if (chunkSize < 0L || body > wav.length || chunkSize > (long) wav.length - body)
            {
                // 损坏/截断头：声明长度超出当前缓冲区，不能据此计算时长
                return 0;
            }
            if ("fmt ".equals(chunkId) && chunkSize >= 16L)
            {
                // fmt 块数据：audioFormat(2)+channels(2)+sampleRate(4)+byteRate(4)
                byteRate = readLe32(wav, pos + 16);
            }
            else if ("data".equals(chunkId))
            {
                dataSize = chunkSize;
            }
            // 块按偶数字节对齐（奇数长度末尾补 1 字节）
            pos = (int) ((long) body + chunkSize + (chunkSize & 1L));
        }
        if (byteRate <= 0L || dataSize <= 0L)
        {
            return 0;
        }
        return (int) Math.round(dataSize * 1000d / byteRate);
    }

    /** 小端 32 位无符号读取（返回 long 防溢出） */
    private static long readLe32(byte[] b, int offset)
    {
        return (b[offset] & 0xFFL)
                | ((b[offset + 1] & 0xFFL) << 8)
                | ((b[offset + 2] & 0xFFL) << 16)
                | ((b[offset + 3] & 0xFFL) << 24);
    }

    /** 百分比保留 1 位小数 */
    private double percent(int passed, int total)
    {
        return total == 0 ? 0d : Math.round(passed * 1000d / total) / 10d;
    }

    /** 比率保留 3 位小数 */
    private static double round3(double v)
    {
        return Math.round(v * 1000d) / 1000d;
    }
}
