# N5 语音容量影子压测（语雀 7.7 /ws/voice 并发路数）
#
# 与 run-loadtest.ps1（HTTP 场景 A/B/C）互补：本脚本只压流式语音端点
# /ws/voice/{sessionId}/caller，按"并发通话路数"口径产出 TTFW 分位、ASR final 时延、
# 错误率与后端 CPU/内存曲线，落盘 JSON/CSV/Markdown 基线，可直接粘入容量基线章节。
#
# 用法：
#   .\voice-capacity.ps1 -Sessions 50 -DurationSeconds 120
#   .\voice-capacity.ps1 -Sessions 100 -DurationSeconds 300 -RampSeconds 60 -ProcessName java
#   .\voice-capacity.ps1 -Token "<JWT>"                              # 已有令牌，跳过登录
#   .\voice-capacity.ps1 -NoAuth                                     # 后端已关闭 WS 鉴权
#   .\voice-capacity.ps1 -Sessions 20 -Robot:$false                  # PCM+stop，只量 ASR final
#   .\voice-capacity.ps1 -Sessions 20 -Robot:$true -Prompt "欠薪怎么办" # ask 驱动，量 TTFW
#   .\voice-capacity.ps1 -DryRun                                     # 只校验参数与脚本编译，不压测
#
# 两种测量路径：
#   - Robot=true（默认）：start 后发送确定性 ask 文本，量“发送 ask → 首个 tts_audio”。
#     不使用 PCM+stop 触发 robot，因为服务端 handleStop 会作废在途 robot 回合，且 Mock ASR
#     final 在 close 时才排空，stop 后的 final 不会再触发 RAG+LLM+TTS。
#   - Robot=false：发送 PCM 后发送 stop，量“发送 stop → asr_final”和 ASR RTF。
#
# 前置（见语雀 7.7 验收）：
#   1) 后端已启动且 /ws/voice 可用；TTFW 路径建议 ai.voice-robot.enabled=true 且 RAG/LLM/TTS
#      已配置可用。ASR 路径建议 voice.engine=mock；mock 引擎务必设
#      voice.mock-asr-partial-delay-ms=0（或 VOICE_MOCK_ASR_PARTIAL_DELAY_MS=0），否则每帧 50ms
#      模拟延迟会在 ASR final 前排队，RTF/ASR final 会混入 Mock 排队时间；
#   2) 压测环境关闭登录验证码（与 P7 场景 A 同一前置），否则用 -Token 传入已有 JWT；
#   3) 路径无 nginx 粘性会话要求：脚本直连后端端口，绕开 /ws/voice 多实例 ip-hash 约束；
#   4) 基线档建议对齐 P7 口径：-Sessions 50 -DurationSeconds 600 -RampSeconds 60。
#
# 门禁：错误率 > -MaxErrorRate（默认 1%）；Robot=true 时 TTFW P95 > -TtfwP95BudgetMs
# （默认 1200ms，对齐语雀 7.3.3 验收）退出码 1。ASR 落后实时率
# （RTF=首帧音频→asr_final 总耗时/音频时长；asrFinalMs 仅度量 stop→asr_final 段）
# 只产出不设卡，作为扩容判断依据（RTF ≥1 表示识别处理跟不上实时）。
# 产物：results\voice-<时间戳>\voice-rounds.csv + voice-summary.json + voice-baseline.md
param(
    [string]$HostUrl = 'localhost',
    [int]$Port = 8080,
    [ValidateSet('http','https')]
    [string]$Protocol = 'http',
    [int]$Sessions = 50,
    [int]$DurationSeconds = 120,
    [int]$RampSeconds = 30,
    [ValidateSet(8000,16000)]
    [int]$SampleRate = 16000,
    [string]$Engine = 'mock',
    [bool]$Robot = $true,
    [ValidateLength(1, 500)]
    [string]$Prompt = '我在餐饮店打工三个月，老板一直拖欠工资不给，没有签劳动合同，我该怎么办？',
    [int]$SpeakMs = 1500,
    [ValidateSet('mix','tone','silence')]
    [string]$AudioMode = 'mix',
    [int]$TimeoutMs = 10000,
    [string]$User = 'admin',
    [string]$Password = 'admin123',
    [string]$Token = '',
    [switch]$NoAuth,
    [string]$ProcessName = 'java',
    [int]$ProcessId = 0,
    [double]$MaxErrorRate = 0.01,
    [int]$TtfwP95BudgetMs = 1200,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$outRoot = Join-Path $dir "results\voice-$stamp"

# ---------------------------------------------------------------- 参数校验
if ($Sessions -lt 1) { throw "Sessions 必须 >= 1" }
if ($DurationSeconds -lt 10) { throw "DurationSeconds 必须 >= 10" }
if ($RampSeconds -lt 0 -or $RampSeconds -ge $DurationSeconds) { throw "RampSeconds 必须 >=0 且小于 DurationSeconds" }
if ($SpeakMs -lt 200 -or $SpeakMs -gt 10000) { throw "SpeakMs 必须在 200~10000 之间" }
if ($TimeoutMs -lt 1000) { throw "TimeoutMs 必须 >= 1000" }

$wsScheme = if ($Protocol -eq 'https') { 'wss' } else { 'ws' }
$wsBase = "${wsScheme}://${HostUrl}:${Port}/ws/voice"
$httpBase = "${Protocol}://${HostUrl}:${Port}"

Write-Host "== N5 语音容量影子压测 ==" -ForegroundColor Cyan
$modeName = if ($Robot) { 'ask→TTS' } else { 'PCM→stop→ASR final' }
Write-Host ("目标 {0} | 并发 {1} 路 | 持续 {2}s | 爬坡 {3}s | 采样率 {4}Hz | 引擎 {5} | 音频 {6} | 模式 {7}" -f `
        $wsBase, $Sessions, $DurationSeconds, $RampSeconds, $SampleRate, $Engine, $AudioMode, $modeName)
if ($Engine -eq 'mock' -and -not $Robot) {
    Write-Host "警告：mock ASR 默认逐帧 50ms 模拟延迟会在 final 前排空；请确认后端已设 VOICE_MOCK_ASR_PARTIAL_DELAY_MS=0，否则 ASR final/RTF 会失真。" -ForegroundColor Yellow
}

# ---------------------------------------------------------------- C# 压测执行器
# 说明：PowerShell 5 没有轻量协程/线程池绑定，50+ WebSocket 并发用 Add-Type 内联 C#
# 最稳；只依赖 .NET Framework 自带的 ClientWebSocket（无第三方包、不引 JMeter 插件）。
$csharp = @'
using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Net.WebSockets;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace VoiceCapacity
{
    public class Options
    {
        public string WsBase;
        public string Token;
        public int Sessions;
        public int DurationSeconds;
        public int RampSeconds;
        public int SampleRate;
        public bool Robot;
        public string Prompt;
        public int SpeakMs;
        public string AudioMode;
        public int TimeoutMs;
        public string Engine;
    }

    public class RoundResult
    {
        public string SessionId;
        public int Round;
        public double ConnectMs;
        public double StartedMs;
        public double AsrFinalMs;
        public double AsrRtf;
        public double TtfwMs;
        public string Status;
        public string Error;
    }

    public static class Runner
    {
        public static async Task<ConcurrentBag<RoundResult>> RunAsync(Options o)
        {
            var bag = new ConcurrentBag<RoundResult>();
            var deadline = DateTime.UtcNow.AddSeconds(o.RampSeconds + o.DurationSeconds);
            var tasks = new List<Task>();
            for (int i = 0; i < o.Sessions; i++)
            {
                int idx = i;
                tasks.Add(Task.Run(async () =>
                {
                    if (o.RampSeconds > 0)
                    {
                        int delay = (int)(o.RampSeconds * 1000L * idx / Math.Max(1, o.Sessions));
                        if (delay > 0) await Task.Delay(delay);
                    }
                    int round = 0;
                    while (DateTime.UtcNow < deadline)
                    {
                        round++;
                        RoundResult r = await RunRoundAsync(o, idx, round);
                        bag.Add(r);
                        // 连接/鉴权级失败不再空转，直接退出该虚拟路
                        if (r.Status != "OK") break;
                    }
                }));
            }
            await Task.WhenAll(tasks);
            return bag;
        }

        private static async Task<RoundResult> RunRoundAsync(Options o, int idx, int round)
        {
            var r = new RoundResult
            {
                SessionId = "v" + idx,
                Round = round,
                AsrFinalMs = -1,
                AsrRtf = -1,
                TtfwMs = -1,
                Status = "ERROR",
                Error = null
            };
            var sw = System.Diagnostics.Stopwatch.StartNew();
            var ws = new ClientWebSocket();
            try
            {
                string sessionId = "cap-" + idx + "-" + round + "-" + DateTime.UtcNow.Ticks;
                string url = o.WsBase.TrimEnd('/') + "/" + sessionId + "/caller";
                if (!string.IsNullOrEmpty(o.Token))
                {
                    url += "?token=" + Uri.EscapeDataString(o.Token);
                }
                using (var cts = new CancellationTokenSource(o.TimeoutMs))
                {
                    await ws.ConnectAsync(new Uri(url), cts.Token);
                }
                r.ConnectMs = sw.Elapsed.TotalMilliseconds;

                string start = "{\"type\":\"start\",\"engine\":\"" + o.Engine
                        + "\",\"format\":\"pcm\",\"sampleRate\":" + o.SampleRate
                        + ",\"robot\":" + (o.Robot ? "true" : "false") + "}";
                if (!await SendTextAsync(ws, start, o.TimeoutMs))
                {
                    r.Error = "send start timeout";
                    return r;
                }
                Message started = await WaitForAsync(ws, "started", o.TimeoutMs);
                if (started == null)
                {
                    r.Error = "no started frame";
                    return r;
                }
                r.StartedMs = sw.Elapsed.TotalMilliseconds;

                if (o.Robot)
                {
                    // N5 robot/TTS 路径：显式 ask 是服务端稳定支持的确定性回合入口。
                    // 不能用 PCM+stop 后等待自动应答：handleStop 会先作废 robot 回合，
                    // Mock ASR final 又在 close 时才排空，stop 后的 final 不会触发 TTS。
                    var askWatch = System.Diagnostics.Stopwatch.StartNew();
                    string ask = "{\"type\":\"ask\",\"text\":\"" + EscapeJson(o.Prompt) + "\"}";
                    if (!await SendTextAsync(ws, ask, o.TimeoutMs))
                    {
                        r.Error = "send ask timeout";
                        return r;
                    }

                    int askDeadline = Environment.TickCount + o.TimeoutMs;
                    while (Environment.TickCount < askDeadline)
                    {
                        int remain = askDeadline - Environment.TickCount;
                        if (remain <= 0) break;
                        Message msg = await ReceiveMessageAsync(ws, remain);
                        if (msg == null) break;
                        string text = msg.Text;
                        if (text.IndexOf("tts_audio", StringComparison.Ordinal) >= 0)
                        {
                            r.TtfwMs = askWatch.Elapsed.TotalMilliseconds;
                            r.Status = "OK";
                            break;
                        }
                        if (text.IndexOf("\"type\":\"error\"", StringComparison.Ordinal) >= 0)
                        {
                            r.Error = Truncate(text, 200);
                            break;
                        }
                    }
                    if (r.Status != "OK")
                    {
                        r.Status = string.IsNullOrEmpty(r.Error) ? "TIMEOUT" : "ERROR";
                        if (string.IsNullOrEmpty(r.Error))
                        {
                            r.Error = "no tts_audio";
                        }
                    }
                    return r;
                }

                int frameCount = Math.Max(1, o.SpeakMs / 20);
                var audioWatch = System.Diagnostics.Stopwatch.StartNew();
                for (int f = 0; f < frameCount; f++)
                {
                    byte[] pcm = BuildFrame(o.SampleRate, o.AudioMode, f);
                    if (!await SendBinaryAsync(ws, pcm, o.TimeoutMs))
                    {
                        r.Error = "send audio timeout at frame " + f;
                        return r;
                    }
                }

                var stopWatch = System.Diagnostics.Stopwatch.StartNew();
                if (!await SendTextAsync(ws, "{\"type\":\"stop\"}", o.TimeoutMs))
                {
                    r.Error = "send stop timeout";
                    return r;
                }

                // Robot=false：以 ASR final 为完成点，并产出 ASR RTF。
                int deadline = Environment.TickCount + o.TimeoutMs;
                while (Environment.TickCount < deadline)
                {
                    int remain = deadline - Environment.TickCount;
                    if (remain <= 0) break;
                    Message msg = await ReceiveMessageAsync(ws, remain);
                    if (msg == null) break;
                    string text = msg.Text;
                    if (text.IndexOf("asr_final", StringComparison.Ordinal) >= 0 && r.AsrFinalMs < 0)
                    {
                        r.AsrFinalMs = stopWatch.Elapsed.TotalMilliseconds;
                        // N5：ASR 落后实时率 = 首帧音频→ASR final 耗时 / 音频时长（≥1 表示跟不上实时）
                        r.AsrRtf = Math.Round(audioWatch.Elapsed.TotalMilliseconds / Math.Max(1, o.SpeakMs), 3);
                        r.Status = "OK";
                        break;
                    }
                    if (text.IndexOf("\"type\":\"error\"", StringComparison.Ordinal) >= 0)
                    {
                        r.Error = Truncate(text, 200);
                        break;
                    }
                }
                if (r.Status != "OK")
                {
                    r.Status = string.IsNullOrEmpty(r.Error) ? "TIMEOUT" : "ERROR";
                    if (string.IsNullOrEmpty(r.Error))
                    {
                        r.Error = "no asr_final";
                    }
                }
                return r;
            }
            catch (Exception e)
            {
                r.Status = "ERROR";
                r.Error = Truncate(e.GetType().Name + ": " + e.Message, 200);
                return r;
            }
            finally
            {
                try { ws.Abort(); } catch (Exception) { }
                try { ws.Dispose(); } catch (Exception) { }
            }
        }

        private class Message
        {
            public string Text;
        }

        private static async Task<bool> SendTextAsync(ClientWebSocket ws, string text, int timeoutMs)
        {
            byte[] bytes = Encoding.UTF8.GetBytes(text);
            using (var cts = new CancellationTokenSource(timeoutMs))
            {
                try
                {
                    await ws.SendAsync(new ArraySegment<byte>(bytes), WebSocketMessageType.Text, true, cts.Token);
                    return true;
                }
                catch (Exception)
                {
                    return false;
                }
            }
        }

        private static async Task<bool> SendBinaryAsync(ClientWebSocket ws, byte[] pcm, int timeoutMs)
        {
            using (var cts = new CancellationTokenSource(timeoutMs))
            {
                try
                {
                    await ws.SendAsync(new ArraySegment<byte>(pcm), WebSocketMessageType.Binary, true, cts.Token);
                    return true;
                }
                catch (Exception)
                {
                    return false;
                }
            }
        }

        private static async Task<Message> WaitForAsync(ClientWebSocket ws, string marker, int timeoutMs)
        {
            int deadline = Environment.TickCount + timeoutMs;
            while (Environment.TickCount < deadline)
            {
                int remain = deadline - Environment.TickCount;
                if (remain <= 0) break;
                Message msg = await ReceiveMessageAsync(ws, remain);
                if (msg == null) return null;
                if (msg.Text.IndexOf(marker, StringComparison.Ordinal) >= 0)
                {
                    return msg;
                }
            }
            return null;
        }

        private static async Task<Message> ReceiveMessageAsync(ClientWebSocket ws, int timeoutMs)
        {
            var buffer = new byte[64 * 1024];
            var ms = new MemoryStream();
            using (var cts = new CancellationTokenSource(timeoutMs))
            {
                try
                {
                    while (true)
                    {
                        WebSocketReceiveResult result = await ws.ReceiveAsync(new ArraySegment<byte>(buffer), cts.Token);
                        if (result.MessageType == WebSocketMessageType.Close)
                        {
                            return null;
                        }
                        ms.Write(buffer, 0, result.Count);
                        if (result.EndOfMessage)
                        {
                            break;
                        }
                        if (ms.Length > 4 * 1024 * 1024)
                        {
                            return null;
                        }
                    }
                }
                catch (Exception)
                {
                    return null;
                }
            }
            var msg = new Message();
            msg.Text = Encoding.UTF8.GetString(ms.ToArray());
            return msg;
        }

        /** 20ms PCM S16LE 单声道：tone=440Hz，silence 全零，mix=100ms 有声/100ms 静音交替 */
        private static byte[] BuildFrame(int rate, string mode, int frameIndex)
        {
            int samples = rate / 50;
            byte[] buf = new byte[samples * 2];
            bool tone = string.Equals(mode, "tone", StringComparison.OrdinalIgnoreCase)
                    || (string.Equals(mode, "mix", StringComparison.OrdinalIgnoreCase) && (frameIndex % 10) < 5);
            if (!tone)
            {
                return buf;
            }
            for (int i = 0; i < samples; i++)
            {
                double t = (frameIndex * samples + i) / (double)rate;
                short v = (short)(Math.Sin(2 * Math.PI * 440.0 * t) * 8000.0);
                buf[i * 2] = (byte)(v & 0xFF);
                buf[i * 2 + 1] = (byte)((v >> 8) & 0xFF);
            }
            return buf;
        }

        private static string EscapeJson(string s)
        {
            if (string.IsNullOrEmpty(s)) return string.Empty;
            var sb = new StringBuilder(s.Length + 8);
            foreach (char c in s)
            {
                switch (c)
                {
                    case '"': sb.Append("\\\""); break;
                    case '\\': sb.Append("\\\\"); break;
                    case '\b': sb.Append("\\b"); break;
                    case '\f': sb.Append("\\f"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\t': sb.Append("\\t"); break;
                    default:
                        if (c < 0x20)
                        {
                            sb.Append("\\u").Append(((int)c).ToString("x4"));
                        }
                        else
                        {
                            sb.Append(c);
                        }
                        break;
                }
            }
            return sb.ToString();
        }

        private static string Truncate(string s, int max)
        {
            if (s == null) return null;
            return s.Length <= max ? s : s.Substring(0, max);
        }
    }
}
'@

Add-Type -TypeDefinition $csharp -Language CSharp -ReferencedAssemblies @('System.dll', 'System.Core.dll')

if ($DryRun) {
    Write-Host "DryRun：参数与执行器编译通过，未发起连接。" -ForegroundColor Yellow
    $dryMode = if ($Robot) { "ask→TTS，prompt=$Prompt" } else { 'PCM→stop→ASR final' }
    Write-Host ("计划：{0} 路 × {1}s（含爬坡 {2}s），模式 {3}，产物目录 {4}" -f `
            $Sessions, $DurationSeconds, $RampSeconds, $dryMode, $outRoot)
    exit 0
}

New-Item -ItemType Directory -Force -Path $outRoot | Out-Null

# ---------------------------------------------------------------- 鉴权令牌
if (-not $NoAuth -and [string]::IsNullOrEmpty($Token)) {
    Write-Host "登录获取 JWT：$User" -ForegroundColor Cyan
    $body = @{ username = $User; password = $Password } | ConvertTo-Json -Compress
    try {
        $login = Invoke-RestMethod -Method Post -Uri "$httpBase/login" -ContentType 'application/json' -Body $body
    }
    catch {
        throw "登录失败：$($_.Exception.Message)。可改用 -Token 传入已有 JWT，或 -NoAuth（仅限后端关闭 WS 鉴权）"
    }
    if (-not $login.token) { throw "登录响应无 token：$($login | ConvertTo-Json -Compress)" }
    $Token = $login.token
}
if ($NoAuth) { $Token = '' }

# ---------------------------------------------------------------- 执行压测（并发 + 资源采样）
$opts = New-Object VoiceCapacity.Options
$opts.WsBase = $wsBase
$opts.Token = $Token
$opts.Sessions = $Sessions
$opts.DurationSeconds = $DurationSeconds
$opts.RampSeconds = $RampSeconds
$opts.SampleRate = $SampleRate
$opts.Robot = $Robot
$opts.Prompt = $Prompt
$opts.SpeakMs = $SpeakMs
$opts.AudioMode = $AudioMode
$opts.TimeoutMs = $TimeoutMs
$opts.Engine = $Engine

$resourceSamples = New-Object System.Collections.ArrayList
$task = [VoiceCapacity.Runner]::RunAsync($opts)
$sampleStopwatch = [System.Diagnostics.Stopwatch]::StartNew()
Write-Host "压测进行中（Ctrl+C 可中断；已发起 $Sessions 路）..." -ForegroundColor Cyan
while (-not $task.IsCompleted) {
    $proc = $null
    if ($ProcessId -gt 0) {
        $proc = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
    } else {
        $proc = Get-Process -Name $ProcessName -ErrorAction SilentlyContinue |
                Sort-Object WorkingSet64 -Descending | Select-Object -First 1
    }
    if ($proc) {
        [void]$resourceSamples.Add([pscustomobject]@{
            t = [math]::Round($sampleStopwatch.Elapsed.TotalSeconds, 1)
            workingSetMb = [math]::Round($proc.WorkingSet64 / 1MB, 1)
            cpuSeconds = [math]::Round($proc.TotalProcessorTime.TotalSeconds, 2)
            threads = $proc.Threads.Count
        })
    }
    Start-Sleep -Seconds 2
}
$results = $task.Result
$wallSeconds = [math]::Round($sampleStopwatch.Elapsed.TotalSeconds, 1)

# ---------------------------------------------------------------- 汇总与基线产物
$rows = @($results | ForEach-Object {
    [pscustomobject]@{
        session = $_.SessionId
        round = $_.Round
        connectMs = [math]::Round($_.ConnectMs, 1)
        startedMs = [math]::Round($_.StartedMs, 1)
        asrFinalMs = [math]::Round($_.AsrFinalMs, 1)
        asrRtf = [math]::Round($_.AsrRtf, 3)
        ttfwMs = [math]::Round($_.TtfwMs, 1)
        status = $_.Status
        error = $_.Error
    }
})

function Get-Percentile($values, [double]$p, [int]$decimals = 1) {
    $vals = @($values | Where-Object { $_ -ge 0 } | Sort-Object)
    if ($vals.Count -eq 0) { return $null }
    $idx = [int][math]::Floor($vals.Count * $p)
    if ($idx -ge $vals.Count) { $idx = $vals.Count - 1 }
    return [math]::Round($vals[$idx], $decimals)
}

$okRows = @($rows | Where-Object { $_.status -eq 'OK' })
$total = $rows.Count
$errorCount = @($rows | Where-Object { $_.status -ne 'OK' }).Count
$errorRate = if ($total -eq 0) { 1.0 } else { [math]::Round($errorCount / $total, 4) }
$ttfwValues = @($okRows | ForEach-Object { $_.ttfwMs })
$asrValues = @($okRows | ForEach-Object { $_.asrFinalMs })
$asrRtfValues = @($okRows | ForEach-Object { $_.asrRtf })
$ttfwP50 = Get-Percentile $ttfwValues 0.50
$ttfwP95 = Get-Percentile $ttfwValues 0.95
$ttfwP99 = Get-Percentile $ttfwValues 0.99
$asrP95 = Get-Percentile $asrValues 0.95
$asrRtfP95 = Get-Percentile $asrRtfValues 0.95 3
$cpuAvg = if ($resourceSamples.Count -gt 0) {
    $first = $resourceSamples[0]; $last = $resourceSamples[$resourceSamples.Count - 1]
    $cpuDelta = $last.cpuSeconds - $first.cpuSeconds
    $tDelta = [math]::Max(0.1, $last.t - $first.t)
    [math]::Round($cpuDelta / $tDelta / [Environment]::ProcessorCount * 100, 1)
} else { $null }
$memMax = if ($resourceSamples.Count -gt 0) {
    ($resourceSamples | Measure-Object workingSetMb -Maximum).Maximum
} else { $null }

$gate = 'PASS'
$gateReasons = @()
if ($errorRate -gt $MaxErrorRate) { $gate = 'FAIL'; $gateReasons += "错误率 $([math]::Round($errorRate*100,2))% > $([math]::Round($MaxErrorRate*100,2))%" }
if ($null -ne $ttfwP95 -and $ttfwP95 -gt $TtfwP95BudgetMs) { $gate = 'FAIL'; $gateReasons += "TTFW P95 ${ttfwP95}ms > ${TtfwP95BudgetMs}ms" }
if ($Robot -and $null -eq $ttfwP95) { $gate = 'FAIL'; $gateReasons += '无成功 TTFW 样本' }

$summary = [pscustomobject]@{
    generatedAt = (Get-Date -Format 'yyyy-MM-dd HH:mm:ss')
    target = $wsBase
    sessions = $Sessions
    durationSeconds = $DurationSeconds
    rampSeconds = $RampSeconds
    sampleRate = $SampleRate
    engine = $Engine
    mode = $(if ($Robot) { 'ask-tts' } else { 'pcm-asr-final' })
    prompt = $(if ($Robot) { $Prompt } else { $null })
    rounds = $total
    wallSeconds = $wallSeconds
    ok = $okRows.Count
    errors = $errorCount
    errorRate = $errorRate
    ttfwP50Ms = $ttfwP50
    ttfwP95Ms = $ttfwP95
    ttfwP99Ms = $ttfwP99
    asrFinalP95Ms = $asrP95
    asrRtfP95 = $asrRtfP95
    cpuAvgPercent = $cpuAvg
    workingSetMaxMb = $memMax
    ttfwP95BudgetMs = $TtfwP95BudgetMs
    maxErrorRate = $MaxErrorRate
    gate = $gate
    gateReasons = $gateReasons
}

$rows | Export-Csv -Path (Join-Path $outRoot 'voice-rounds.csv') -NoTypeInformation -Encoding UTF8
$summary | ConvertTo-Json -Depth 4 | Set-Content (Join-Path $outRoot 'voice-summary.json') -Encoding UTF8
$resourceSamples | Export-Csv -Path (Join-Path $outRoot 'voice-resources.csv') -NoTypeInformation -Encoding UTF8

$md = @()
$md += '# 语音容量影子压测基线（N5 / 语雀 7.7）'
$md += ''
$md += "- 生成时间：$($summary.generatedAt)"
$md += "- 目标端点：``$wsBase``（直连后端，绕开 nginx 粘性约束）"
$md += "- 规格：$Sessions 路并发 × ${DurationSeconds}s（含爬坡 ${RampSeconds}s），采样率 ${SampleRate}Hz，引擎 $Engine，模式 $(if ($Robot) { 'ask→TTS' } else { 'PCM→stop→ASR final' })"
if ($Robot) {
    $md += "- Ask 文本：$Prompt"
}
$md += "- 轮次：$total 轮，成功 $($okRows.Count)，错误 $errorCount，墙钟 ${wallSeconds}s"
$md += ''
$md += '| 指标 | 实测 |'
$md += '| --- | --- |'
$md += "| TTFW P50 | $(if($null -eq $ttfwP50){'—'}else{"${ttfwP50}ms"}) |"
$md += "| TTFW P95（预算 ${TtfwP95BudgetMs}ms） | $(if($null -eq $ttfwP95){'—'}else{"${ttfwP95}ms"}) |"
$md += "| TTFW P99 | $(if($null -eq $ttfwP99){'—'}else{"${ttfwP99}ms"}) |"
$md += "| ASR final P95 | $(if($null -eq $asrP95){'—'}else{"${asrP95}ms"}) |"
$md += "| ASR 落后实时率 P95（RTF） | $(if($null -eq $asrRtfP95){'—'}else{"${asrRtfP95}"}) |"
$md += "| 错误率（上限 $([math]::Round($MaxErrorRate*100,2))%） | $([math]::Round($errorRate*100,2))% |"
$md += "| 后端 CPU 均值（全核） | $(if($null -eq $cpuAvg){'—'}else{"${cpuAvg}%"}) |"
$md += "| 后端内存峰值 | $(if($null -eq $memMax){'—'}else{"${memMax}MB"}) |"
$md += "| 门禁 | $gate $(if($gateReasons.Count -gt 0){'（' + ($gateReasons -join '；') + '）'}else{''}) |"
$md += ''
if ($Robot) {
    $md += '> 口径：TTFW = 发送 ask 文本 → 首个 tts_audio（确定性 robot/TTS 回合，包含服务端 RAG/LLM/TTS 链路）。'
    $md += '> 该模式不发送 PCM/stop，因此不产出 ASR final 与 ASR RTF；如需 ASR 容量请使用 -Robot:$false。'
} else {
    $md += '> 口径：ASR final 时延 = 发送 stop（语音段结束）→ asr_final；'
    $md += '> ASR 落后实时率 RTF = 首帧音频→ASR final 耗时 / 音频时长（≥1 表示识别处理跟不上实时）。'
    $md += '> 该模式不触发 TTS，因此 TTFW 为空；如需 robot/TTS 容量请使用默认 -Robot:$true。'
}
$md += '> 扩容建议按"目标路数 = 实测稳定路数 × 2 余量"给出（语雀 7.7）。'
if ($Engine -eq 'mock' -and -not $Robot) {
    $md += '> Mock ASR：后端须设 voice.mock-asr-partial-delay-ms=0，否则逐帧 50ms 模拟延迟会排入 ASR final，ASR final/RTF 含 Mock 排队时间。'
}
$md | Set-Content -Path (Join-Path $outRoot 'voice-baseline.md') -Encoding UTF8

Write-Host "`n===== 语音容量基线 =====" -ForegroundColor Green
$summary | Format-List
Write-Host "明细：$(Join-Path $outRoot 'voice-rounds.csv')"
Write-Host "资源：$(Join-Path $outRoot 'voice-resources.csv')"
Write-Host "基线：$(Join-Path $outRoot 'voice-baseline.md')"
if ($gate -eq 'FAIL') {
    Write-Host ("门禁未通过：" + ($gateReasons -join '；')) -ForegroundColor Red
    exit 1
}
Write-Host "门禁通过。" -ForegroundColor Green
