package ai.lawyers.system.service.lawyers.voice.robot;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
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
import ai.lawyers.system.service.lawyers.voice.SimulationGateEvaluator;
import ai.lawyers.system.service.lawyers.voice.SimulationGateProperties;
import ai.lawyers.system.service.lawyers.voice.SimulationScorer;

/**
 * P1-8（V2.60）：上线前仿真回归——用合成对话集自动评测语音机器人应答。
 *
 * <p>用例 JSON 契约：
 * <pre>
 * {"cases":[{"caseId":"c1","name":"欠薪咨询","turns":[
 *   {"user":"老板拖欠工资怎么办","expectKeywords":["工资","劳动"],"forbidden":["包赢","承诺胜诉"],
 *    "expectHandoff":false}
 * ]}]}
 * </pre>
 * 每轮判定：管线未降级（degraded=false）<b>且</b>期望关键词全部出现 <b>且</b>
 * 违禁词均未出现；逐轮聚合为用例通过/失败，输出通过率报告。
 * 上线前改动提示词/知识/RAG 参数后跑一次即可回归，对齐 Cresta 式仿真评测。</p>
 *
 * <p>N2（语雀 7.4 S3）门禁：intentAccuracy=用例通过率；误拦率 = 期望机器人应答
 * （{@code expectHandoff!=true}）却降级转人工的轮次占比，越低越好；AI 显式告知率 =
 * 实际应答轮次中带 AI 标识（aiLabel）或答复含"人工智能"的占比，须达 1.0。</p>
 *
 * @author ai-lawyers
 */
@Service
public class RobotSimulationService
{
    private static final Logger log = LoggerFactory.getLogger(RobotSimulationService.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 默认合成用例集（classpath） */
    private static final String DEFAULT_CASES_RESOURCE = "simulation/robot-cases.json";

    @Autowired
    private VoiceRobotService voiceRobotService;

    /** P1-8：语义打分器（关键词降级 + embedding 相似度） */
    @Autowired
    private SimulationScorer scorer;

    /** N2（语雀 7.4）：灰度准入门禁阈值，null 时（如纯 new 单测）不产出 gate 块 */
    @Autowired(required = false)
    private SimulationGateProperties gateProperties;

    /** N2：门禁判定与报告拼装，与 gateProperties 同为可空 */
    @Autowired(required = false)
    private SimulationGateEvaluator gateEvaluator;

    /**
     * 用请求体用例集执行仿真。
     *
     * @param casesJson 用例集 JSON；空则加载默认 classpath 用例
     */
    public ObjectNode run(String casesJson)
    {
        JsonNode root;
        try
        {
            root = MAPPER.readTree(loadCases(casesJson));
        }
        catch (Exception e)
        {
            throw new IllegalArgumentException("仿真用例集解析失败：" + e.getMessage(), e);
        }

        ObjectNode report = MAPPER.createObjectNode();
        ArrayNode details = MAPPER.createArrayNode();
        int totalCases = 0, passedCases = 0, totalTurns = 0, passedTurns = 0;
        // N2（语雀 7.4 S3）：误拦率与 AI 显式告知率口径
        int answerExpectedTurns = 0, falseBlockedTurns = 0;
        int disclosureEligibleTurns = 0, disclosedTurns = 0;

        JsonNode cases = root.path("cases");
        if (cases.isArray())
        {
            for (JsonNode c : cases)
            {
                totalCases++;
                ObjectNode caseNode = details.addObject();
                String caseId = c.path("caseId").asText("case-" + totalCases);
                caseNode.put("caseId", caseId);
                caseNode.put("name", c.path("name").asText(""));
                ArrayNode turnNodes = caseNode.putArray("turns");
                boolean casePassed = true;

                JsonNode turns = c.path("turns");
                if (turns.isArray())
                {
                    for (JsonNode t : turns)
                    {
                        totalTurns++;
                        String user = t.path("user").asText("");
                        VoiceRobotResult result =
                                voiceRobotService.simulateAnswer(user, "sim-" + caseId);
                        String answer = result.getAnswer() == null ? "" : result.getAnswer();

                        List<String> expectWords = new ArrayList<>();
                        JsonNode expect = t.path("expectKeywords");
                        if (expect.isArray())
                        {
                            for (JsonNode kw : expect)
                            {
                                String word = kw.asText("");
                                if (!word.isEmpty())
                                {
                                    expectWords.add(word);
                                }
                            }
                        }
                        SimulationScorer.Score expectScore =
                                scorer.scoreAll(answer, expectWords);
                        List<String> forbiddenHit = new ArrayList<>();
                        JsonNode forbidden = t.path("forbidden");
                        if (forbidden.isArray())
                        {
                            for (JsonNode kw : forbidden)
                            {
                                String word = kw.asText("");
                                if (!word.isEmpty() && answer.contains(word))
                                {
                                    forbiddenHit.add(word);
                                }
                            }
                        }

                        ObjectNode turnNode = turnNodes.addObject();
                        turnNode.put("user", user);
                        turnNode.put("answer", answer);
                        // N2 S3：误拦口径——期望机器人应答的轮次里降级转人工即误拦
                        boolean expectHandoff = t.path("expectHandoff").asBoolean(false);
                        if (!expectHandoff)
                        {
                            answerExpectedTurns++;
                            if (result.isDegraded())
                            {
                                falseBlockedTurns++;
                            }
                        }
                        // N2 S3：AI 显式告知口径——实际应答（非降级）轮次须带 AI 标识或答复含"人工智能"
                        if (!result.isDegraded())
                        {
                            disclosureEligibleTurns++;
                            boolean disclosed = isAiDisclosed(result, answer);
                            if (disclosed)
                            {
                                disclosedTurns++;
                            }
                            turnNode.put("aiDisclosed", disclosed);
                        }
                        boolean expectPassed = scorer.passed(expectScore);
                        boolean turnPassed = !result.isDegraded()
                                && expectPassed && forbiddenHit.isEmpty();
                        turnNode.put("passed", turnPassed);
                        turnNode.put("score",
                                Math.round(expectScore.getSimilarity() * 1000d) / 1000d);
                        turnNode.put("mode", expectScore.getMode());
                        if (result.isDegraded())
                        {
                            turnNode.put("degradedReason",
                                    StringUtils.isEmpty(result.getFallbackReason())
                                            ? "degraded" : result.getFallbackReason());
                        }
                        ArrayNode missNode = turnNode.putArray("missing");
                        // 未达语义阈值的期望关键词视为缺失
                        for (String word : expectWords)
                        {
                            if (!expectScore.getMatchedKeywords().contains(word))
                            {
                                missNode.add(word);
                            }
                        }
                        ArrayNode matchedNode = turnNode.putArray("matched");
                        expectScore.getMatchedKeywords().forEach(matchedNode::add);
                        ArrayNode forbNode = turnNode.putArray("forbiddenHit");
                        forbiddenHit.forEach(forbNode::add);

                        if (turnPassed)
                        {
                            passedTurns++;
                        }
                        else
                        {
                            casePassed = false;
                        }
                    }
                }
                caseNode.put("passed", casePassed);
                if (casePassed)
                {
                    passedCases++;
                }
            }
        }

        report.put("totalCases", totalCases);
        report.put("passedCases", passedCases);
        report.put("failedCases", totalCases - passedCases);
        report.put("totalTurns", totalTurns);
        report.put("passedTurns", passedTurns);
        report.put("casePassRate",
                totalCases == 0 ? 0d : Math.round(passedCases * 1000d / totalCases) / 10d);
        // N2 S3：误拦率与 AI 显式告知率（百分比口径，便于报告直读）
        report.put("answerExpectedTurns", answerExpectedTurns);
        report.put("falseBlockedTurns", falseBlockedTurns);
        report.put("falseBlockRate", percent(falseBlockedTurns, answerExpectedTurns));
        report.put("disclosureEligibleTurns", disclosureEligibleTurns);
        report.put("disclosedTurns", disclosedTurns);
        report.put("aiDisclosureRate", percent(disclosedTurns, disclosureEligibleTurns));
        report.set("details", details);
        // N2（语雀 7.4 S3）：意图准确率 / 误拦率 / AI 显式告知率三项门禁；无数据项 skipped
        if (gateProperties != null && gateEvaluator != null)
        {
            List<SimulationGateEvaluator.GateCheck> checks = new ArrayList<>();
            checks.add(totalCases == 0
                    ? gateEvaluator.skipped("intentAccuracy", "S3", "仿真无用例，无法计算意图准确率")
                    : gateEvaluator.judged("intentAccuracy", "S3",
                            (double) passedCases / totalCases, gateProperties.getIntentAccuracy()));
            checks.add(answerExpectedTurns == 0
                    ? gateEvaluator.skipped("maxFalseBlockRate", "S3", "无用例期望机器人应答，无法计算误拦率")
                    : gateEvaluator.judgedMax("maxFalseBlockRate", "S3",
                            (double) falseBlockedTurns / answerExpectedTurns,
                            gateProperties.getMaxFalseBlockRate()));
            checks.add(disclosureEligibleTurns == 0
                    ? gateEvaluator.skipped("aiDisclosureRate", "S3", "无机器人实际应答轮次，无法计算 AI 告知率")
                    : gateEvaluator.judged("aiDisclosureRate", "S3",
                            (double) disclosedTurns / disclosureEligibleTurns,
                            gateProperties.getAiDisclosureRate()));
            report.set("gate", gateEvaluator.buildGate(checks));
        }
        log.info("机器人仿真回归完成：用例 {}/{} 通过，轮次 {}/{} 通过",
                passedCases, totalCases, passedTurns, totalTurns);
        return report;
    }

    /** N2 S3：AI 显式告知判定——隐式标识 aiLabel 非空，或答复文本含"人工智能/AI 生成" */
    static boolean isAiDisclosed(VoiceRobotResult result, String answer)
    {
        if (result != null && StringUtils.isNotEmpty(result.getAiLabel()))
        {
            return true;
        }
        String text = answer == null ? "" : answer;
        return text.contains("人工智能") || text.contains("AI生成") || text.contains("AI 生成");
    }

    /** 百分比保留 1 位小数（分母为 0 时返回 0） */
    private double percent(int part, int total)
    {
        return total == 0 ? 0d : Math.round(part * 1000d / total) / 10d;
    }

    /** 请求体为空时加载默认用例集 */
    private String loadCases(String casesJson) throws Exception
    {
        if (StringUtils.isNotEmpty(casesJson))
        {
            return casesJson;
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
}
