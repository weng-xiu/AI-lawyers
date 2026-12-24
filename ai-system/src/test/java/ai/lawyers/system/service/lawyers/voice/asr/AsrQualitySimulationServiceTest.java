package ai.lawyers.system.service.lawyers.voice.asr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ai.lawyers.system.service.lawyers.voice.SimulationGateEvaluator;
import ai.lawyers.system.service.lawyers.voice.SimulationGateProperties;

/**
 * {@link AsrQualitySimulationService} 单测：双模式金标准、CER 聚合、skipped 边界、
 * 「越低越好」门禁（CER / 空报告 / 转写失败率 / 转写耗时比）与 null 守卫。
 * 纯 JUnit5 + 桩 AsrEngine，不触网、不依赖真实音频。
 */
class AsrQualitySimulationServiceTest
{
    private AsrQualitySimulationService service;

    @BeforeEach
    void setUp()
    {
        service = new AsrQualitySimulationService();
        ReflectionTestUtils.setField(service, "cerMetric", new AsrCerMetric());
        // asrEngine / gate 组件默认不注入，由各用例按需装配
    }

    /** 注入门禁组件（默认 maxCerRate=0.10、失败率 0.02、耗时比 0.10） */
    private void attachGate()
    {
        ReflectionTestUtils.setField(service, "gateProperties", new SimulationGateProperties());
        ReflectionTestUtils.setField(service, "gateEvaluator", new SimulationGateEvaluator());
    }

    /** 桩 ASR 引擎：忽略音频内容，固定返回给定文本 */
    private void attachStubEngine(String transcript)
    {
        ReflectionTestUtils.setField(service, "asrEngine",
                (ai.lawyers.system.service.lawyers.voice.AsrEngine)
                        (audio, format, sampleRate, options) -> transcript);
    }

    /** 桩 ASR 引擎：固定睡眠后返回文本，用于转写耗时比门禁 */
    private void attachSlowEngine(String transcript, long sleepMs)
    {
        ReflectionTestUtils.setField(service, "asrEngine",
                (ai.lawyers.system.service.lawyers.voice.AsrEngine) (audio, format, sampleRate, options) -> {
                    try
                    {
                        Thread.sleep(sleepMs);
                    }
                    catch (InterruptedException e)
                    {
                        Thread.currentThread().interrupt();
                    }
                    return transcript;
                });
    }

    /** 按名称取 gate 检查项 */
    private ObjectNode gateItem(ObjectNode report, String name)
    {
        for (JsonNode item : report.get("gate").get("items"))
        {
            if (name.equals(item.get("name").asText()))
            {
                return (ObjectNode) item;
            }
        }
        throw new AssertionError("gate 缺少检查项：" + name);
    }

    @Test
    void run_mixedSamples_aggregatesCer()
    {
        // A 完全一致 cer=0；B ref「工资」hyp「工某某」cer=1.0 → 平均 0.5，1 过 1 败
        String json = "{\"samples\":["
                + "{\"sampleId\":\"a\",\"referenceText\":\"老板拖欠工资\",\"hypothesisText\":\"老板拖欠工资\"},"
                + "{\"sampleId\":\"b\",\"referenceText\":\"工资\",\"hypothesisText\":\"工某某\"}]}";
        ObjectNode report = service.run(json);
        assertEquals(2, report.get("totalSamples").asInt());
        assertEquals(1, report.get("passedSamples").asInt());
        assertEquals(1, report.get("failedSamples").asInt());
        assertEquals(0, report.get("skippedSamples").asInt());
        assertEquals(0.5d, report.get("avgCerRate").asDouble(), 0.0001);
    }

    @Test
    void run_audioBranch_transcribesAndScores()
    {
        // 无 hypothesisText、有 audioPath：复用现有 classpath 资源做音频占位，桩引擎返回固定转写
        attachStubEngine("老板拖欠工资");
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"老板拖欠工资\","
                + "\"audioPath\":\"simulation/asr-golden-samples.json\",\"format\":\"wav\",\"sampleRate\":16000}]}";
        ObjectNode report = service.run(json);
        assertEquals(1, report.get("totalSamples").asInt());
        assertEquals(1, report.get("passedSamples").asInt());
        assertEquals(0d, report.get("avgCerRate").asDouble(), 0.0001);
        assertEquals("老板拖欠工资", report.get("details").get(0).get("hypothesisText").asText());
    }

    @Test
    void run_audioPathButNoEngine_sampleSkipped()
    {
        // 未注入 AsrEngine：音频分支样本 skipped，不计入 avgCerRate
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"工资\","
                + "\"audioPath\":\"simulation/x.wav\"}]}";
        ObjectNode report = service.run(json);
        assertEquals(1, report.get("totalSamples").asInt());
        assertEquals(1, report.get("skippedSamples").asInt());
        assertTrue(report.get("details").get(0).get("skipped").asBoolean());
        assertEquals(0d, report.get("avgCerRate").asDouble(), 0.0001);
    }

    @Test
    void run_noHypothesisAndNoAudioPath_sampleSkipped()
    {
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"工资\"}]}";
        ObjectNode report = service.run(json);
        assertEquals(1, report.get("skippedSamples").asInt());
        assertTrue(report.get("details").get(0).get("reason").asText().contains("缺少"));
    }

    @Test
    void run_badJson_rejected()
    {
        assertThrows(IllegalArgumentException.class, () -> service.run("not json"));
    }

    @Test
    void run_emptySamples_emptyReportGateFails()
    {
        attachGate();
        ObjectNode report = service.run("{\"samples\":[]}");
        assertEquals(0, report.get("totalSamples").asInt());
        assertEquals(0d, report.get("avgCerRate").asDouble(), 0.0001);
        // 无有效评测样本：CER 项 skipped，但空报告项判失败
        assertEquals("skipped", gateItem(report, "maxCerRate").get("status").asText());
        ObjectNode emptyReport = gateItem(report, "emptyReportRate");
        assertEquals("judged", emptyReport.get("status").asText());
        assertFalse(emptyReport.get("passed").asBoolean());
        assertFalse(report.get("gate").get("passed").asBoolean());
    }

    @Test
    void run_withGate_passingCer_gatePassed()
    {
        attachGate();
        // ref 10 字仅末段 1 字替换（资→次）：cer=0.1 ≤ 0.10，judged 且 direction=down
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"老板拖欠我三个月工资\","
                + "\"hypothesisText\":\"老板拖欠我三个月工次\"}]}";
        ObjectNode report = service.run(json);
        ObjectNode cerItem = gateItem(report, "maxCerRate");
        assertEquals("judged", cerItem.get("status").asText());
        assertEquals("down", cerItem.get("direction").asText());
        assertEquals(0.10d, cerItem.get("thresholdRate").asDouble(), 0.0001);
        assertTrue(cerItem.get("passed").asBoolean());
        // 纯文本样本不产生转写尝试与耗时数据 → 两项 skipped，不拖累总判定
        assertEquals("skipped", gateItem(report, "maxTranscribeFailureRate").get("status").asText());
        assertEquals("skipped", gateItem(report, "maxTranscribeTimeRatio").get("status").asText());
        assertTrue(report.get("gate").get("passed").asBoolean());
    }

    @Test
    void run_withGate_failingCer_gateFailed()
    {
        attachGate();
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"工资\","
                + "\"hypothesisText\":\"工某某\"}]}";
        ObjectNode report = service.run(json);
        ObjectNode item = gateItem(report, "maxCerRate");
        assertEquals("judged", item.get("status").asText());
        assertFalse(item.get("passed").asBoolean());
        assertFalse(report.get("gate").get("passed").asBoolean());
    }

    @Test
    void run_audioTranscribeFailure_countsFailureRateAndGateFails()
    {
        // 音频分支转写抛异常：尝试 1 次失败 1 次，失败率 100% 远超 2% 门槛
        attachGate();
        ReflectionTestUtils.setField(service, "asrEngine",
                (ai.lawyers.system.service.lawyers.voice.AsrEngine) (audio, format, sampleRate, options) -> {
                    throw new IllegalStateException("engine down");
                });
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"工资\","
                + "\"audioPath\":\"simulation/asr-golden-samples.json\"}]}";
        ObjectNode report = service.run(json);
        assertEquals(1, report.get("transcribeAttempts").asInt());
        assertEquals(1, report.get("transcribeFailures").asInt());
        assertEquals(1.0d, report.get("transcribeFailureRate").asDouble(), 0.0001);
        ObjectNode item = gateItem(report, "maxTranscribeFailureRate");
        assertEquals("judged", item.get("status").asText());
        assertFalse(item.get("passed").asBoolean());
        assertFalse(report.get("gate").get("passed").asBoolean());
    }

    @Test
    void run_audioWithoutEngine_countsAsTranscribeFailure()
    {
        // 引擎未装配同样计入失败：验收不允许"环境缺失即放过"
        attachGate();
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"工资\","
                + "\"audioPath\":\"simulation/asr-golden-samples.json\"}]}";
        ObjectNode report = service.run(json);
        assertEquals(1, report.get("transcribeAttempts").asInt());
        assertEquals(1, report.get("transcribeFailures").asInt());
        assertFalse(gateItem(report, "maxTranscribeFailureRate").get("passed").asBoolean());
    }

    @Test
    void run_audioTimedSample_timeRatioGateFails()
    {
        // 音频声明时长 10ms、转写耗时约 50ms → 耗时比约 5，远超 1/10 门槛
        attachGate();
        attachSlowEngine("老板拖欠工资", 50L);
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"老板拖欠工资\","
                + "\"audioPath\":\"simulation/asr-golden-samples.json\",\"audioDurationMs\":10}]}";
        ObjectNode report = service.run(json);
        assertEquals(1, report.get("timedSamples").asInt());
        assertTrue(report.get("maxTranscribeTimeRatio").asDouble() > 0.10d);
        ObjectNode item = gateItem(report, "maxTranscribeTimeRatio");
        assertEquals("judged", item.get("status").asText());
        assertEquals("down", item.get("direction").asText());
        assertFalse(item.get("passed").asBoolean());
    }

    @Test
    void wavDurationMs_parsesStandardPcmHeader()
    {
        // byteRate=32000B/s、data=32000B → 时长 1000ms
        assertEquals(1000, AsrQualitySimulationService.wavDurationMs(wavWithData(32000, 32000)));
        // 半秒：data=16000B
        assertEquals(500, AsrQualitySimulationService.wavDurationMs(wavWithData(32000, 16000)));
        // 非 WAV / 过短 / data 为 0 一律返回 0
        assertEquals(0, AsrQualitySimulationService.wavDurationMs(new byte[] {1, 2, 3}));
        assertEquals(0, AsrQualitySimulationService.wavDurationMs(null));
        assertEquals(0, AsrQualitySimulationService.wavDurationMs(wavWithData(32000, 0)));
        assertEquals(0, AsrQualitySimulationService.wavDurationMs(wavWithBadMagic(32000, 16)));
    }

    @Test
    void wavDurationMs_rejectsTruncatedDataLengthBeyondBuffer()
    {
        // 44 字节头声明 100 字节 data，但文件在 data 头后结束：损坏/截断 WAV 不得虚高时长
        byte[] truncated = wavHeaderOnly(32000, 100);
        assertEquals(0, AsrQualitySimulationService.wavDurationMs(truncated));
    }

    @Test
    void wavDurationMs_skipsOddMetadataChunkBeforeFormat()
    {
        byte[] wav = wavWithOddMetadataBeforeFormat(32000, 16000);
        assertEquals(500, AsrQualitySimulationService.wavDurationMs(wav));
    }

    @Test
    void wavDurationMs_parsesWhenDataPrecedesFormat()
    {
        byte[] wav = wavWithDataBeforeFormat(32000, 16000);
        assertEquals(500, AsrQualitySimulationService.wavDurationMs(wav));
    }

    /** 构造带实际 data 字节的标准 PCM WAV */
    private static byte[] wavWithData(int byteRate, int dataSize)
    {
        byte[] wav = wavHeaderOnly(byteRate, dataSize);
        if (dataSize > 0)
        {
            byte[] result = new byte[wav.length + dataSize];
            System.arraycopy(wav, 0, result, 0, wav.length);
            return result;
        }
        return wav;
    }

    /** 构造 44 字节标准 PCM WAV 头（dataSize 仅写入头声明，不附带 data 体） */
    private static byte[] wavHeaderOnly(int byteRate, int dataSize)
    {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        b.putInt(36 + dataSize);
        b.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        b.putInt(16);
        b.putShort((short) 1);
        b.putShort((short) 1);
        b.putInt(16000);
        b.putInt(byteRate);
        b.putShort((short) 2);
        b.putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII));
        b.putInt(dataSize);
        return b.array();
    }

    private static byte[] wavWithBadMagic(int byteRate, int dataSize)
    {
        byte[] wav = wavWithData(byteRate, dataSize);
        wav[0] = 'X';
        return wav;
    }

    /** RIFF/WAVE 后先放一个奇数长度 LIST 块（含 padding），再放 fmt 与 data */
    private static byte[] wavWithOddMetadataBeforeFormat(int byteRate, int dataSize)
    {
        int metadataBlockLength = 10; // id(4)+size(4)+body(1)+padding(1)
        ByteBuffer b = ByteBuffer.allocate(12 + metadataBlockLength + 24 + 8 + dataSize)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        b.putInt(4 + metadataBlockLength + 24 + 8 + dataSize);
        b.put("WAVE".getBytes(StandardCharsets.US_ASCII));

        b.put("LIST".getBytes(StandardCharsets.US_ASCII));
        b.putInt(1);
        b.put((byte) 'X');
        b.put((byte) 0);

        putFmtChunk(b, byteRate);

        b.put("data".getBytes(StandardCharsets.US_ASCII));
        b.putInt(dataSize);
        b.put(new byte[dataSize]);
        return b.array();
    }

    /** data 块位于 fmt 之前，验证遍历不会在首个 data 块提前结束 */
    private static byte[] wavWithDataBeforeFormat(int byteRate, int dataSize)
    {
        ByteBuffer b = ByteBuffer.allocate(12 + 8 + dataSize + 24).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        b.putInt(4 + 8 + dataSize + 24);
        b.put("WAVE".getBytes(StandardCharsets.US_ASCII));

        b.put("data".getBytes(StandardCharsets.US_ASCII));
        b.putInt(dataSize);
        b.put(new byte[dataSize]);

        putFmtChunk(b, byteRate);
        return b.array();
    }

    private static void putFmtChunk(ByteBuffer b, int byteRate)
    {
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        b.putInt(16);
        b.putShort((short) 1);
        b.putShort((short) 1);
        b.putInt(16000);
        b.putInt(byteRate);
        b.putShort((short) 2);
        b.putShort((short) 16);
    }

    @Test
    void run_withoutGate_noGateNode()
    {
        // 不注入门禁组件：无 gate 节点，单样本仍按默认 0.10 判通过
        String json = "{\"samples\":[{\"sampleId\":\"a\",\"referenceText\":\"老板拖欠工资\","
                + "\"hypothesisText\":\"老板拖欠工资\"}]}";
        ObjectNode report = service.run(json);
        assertFalse(report.has("gate"));
        assertEquals(1, report.get("passedSamples").asInt());
    }

    @Test
    void run_defaultGoldenResource_smokeWithinThreshold()
    {
        // 加载 classpath 默认金标准集：纯文本对、不读音频不联网，平均 CER 应在 0.10 内
        ObjectNode report = service.run(null);
        assertEquals(5, report.get("totalSamples").asInt());
        assertEquals(0, report.get("skippedSamples").asInt());
        assertTrue(report.get("avgCerRate").asDouble() <= 0.10d,
                "默认金标准集平均 CER 应不高于 0.10，实际=" + report.get("avgCerRate"));
    }
}
