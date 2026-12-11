using System.Diagnostics;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace AcademicDesktop;

public sealed class ApiClient : IDisposable
{
    private readonly HttpClient http;
    public string? Token { get; set; }
    public long LastMilliseconds { get; private set; }
    public Uri BaseAddress => http.BaseAddress!;
    public ApiClient(string address)
    {
        if (!Uri.TryCreate(address.TrimEnd('/') + "/", UriKind.Absolute, out var uri) ||
            !(uri.Scheme == "https" || (uri.Scheme == "http" && uri.IsLoopback)) || !string.IsNullOrEmpty(uri.UserInfo))
            throw new InvalidOperationException("远程服务器必须使用 HTTPS；本机调试可使用 http://127.0.0.1:8080。");
        var handler = new SocketsHttpHandler { PooledConnectionLifetime = TimeSpan.FromMinutes(5), MaxConnectionsPerServer = 8, AllowAutoRedirect = false };
        try
        {
            ServerCertificateTrust.Configure(handler, uri);
            http = new HttpClient(handler) { BaseAddress = uri, Timeout = TimeSpan.FromSeconds(15) };
        }
        catch { handler.Dispose(); throw; }
    }
    public Task<JsonNode> Get(string path, CancellationToken cancellation = default, bool allowBackground = false) =>
        Send(HttpMethod.Get, path, null, cancellation, allowBackground);
    public Task<JsonNode> Post(string path, object body) => Send(HttpMethod.Post, path, JsonSerializer.Serialize(body), default);
    public Task<JsonNode> PostJson(string path, string json) => Send(HttpMethod.Post, path, json, default);
    private async Task<JsonNode> Send(HttpMethod method, string path, string? body, CancellationToken cancellation, bool allowBackground = false)
    {
        var target = new Uri(http.BaseAddress!, path);
        if (target.Scheme != http.BaseAddress!.Scheme || target.Host != http.BaseAddress.Host || target.Port != http.BaseAddress.Port ||
            !string.IsNullOrEmpty(target.UserInfo))
            throw new InvalidOperationException("API 请求必须保持当前服务器地址，不能将会话或专用证书信任转交其他服务。");
        using var request = new HttpRequestMessage(method, target);
        if (allowBackground) request.Headers.Add("Prefer", "respond-async");
        if (Token != null) request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", Token);
        if (body != null) request.Content = new StringContent(body, Encoding.UTF8, "application/json");
        var timer = Stopwatch.StartNew();
        try
        {
            using var response = await http.SendAsync(request, cancellation);
            string text = await response.Content.ReadAsStringAsync(cancellation);
            LastMilliseconds = timer.ElapsedMilliseconds;
            JsonNode? value;
            try { value = JsonNode.Parse(text); }
            catch (JsonException) { throw new InvalidOperationException($"服务返回了非 JSON 响应（HTTP {(int)response.StatusCode}）。请检查 API 地址。"); }
            if (!response.IsSuccessStatusCode)
            {
                if (response.StatusCode == HttpStatusCode.Unauthorized) Token = null;
                throw new ApiFailure((int)response.StatusCode, value?.Text("message") ?? "请求失败，请稍后重试", value?.Text("code") ?? "");
            }
            return value ?? new JsonObject();
        }
        catch (TaskCanceledException) when (!cancellation.IsCancellationRequested)
        { throw new InvalidOperationException(method == HttpMethod.Get ? "服务响应超时，筛选条件已保留。" : "请求超时，结果可能已提交；请先刷新状态，再决定是否重试。"); }
        catch (HttpRequestException error) when (error.HttpRequestError == HttpRequestError.SecureConnectionError)
        { throw new InvalidOperationException("无法验证服务器 HTTPS 证书，请检查系统时间、服务器地址和客户端版本。"); }
        catch (HttpRequestException) { throw new InvalidOperationException("无法连接 API，请检查服务器地址和后端运行状态。"); }
    }
    public void Dispose() => http.Dispose();
}
public sealed class ApiFailure(int status, string message, string code = "") : Exception(message) { public int Status { get; } = status; public string Code { get; } = code; }
public static class JsonValues
{
    public static string Text(this JsonNode node, string key, string fallback = "") => node[key]?.ToString() ?? fallback;
    public static long Number(this JsonNode node, string key) => long.TryParse(node[key]?.ToString(), out var n) ? n : 0;
    public static bool Flag(this JsonNode node, string key) => node[key]?.ToString().Equals("true", StringComparison.OrdinalIgnoreCase) == true;
    public static IEnumerable<JsonNode> Items(this JsonNode node) => node.AsArray().Where(x => x != null).Select(x => x!);
}
public record ReferenceItem(string Id, string Name);
public sealed class ScholarVm(JsonNode data)
{
    public JsonNode Data { get; } = data;
    public string Id => Data.Text("id"); public string Name => Data.Text("name");
    public string InstitutionName => Data.Text("institutionName", "机构未知");
    public string Label => Id == "" ? Name : $"{Name} · {Id} · {InstitutionName}";
    public string ClaimLabel => Data.Flag("claimed") ? "已认领" : "待认领";
}
public sealed class WorkVm(JsonNode data)
{
    public JsonNode Data { get; } = data;
    public string Id => Data.Text("id"); public string Title => (Data.Text("lifecycleState") == "RETRACTED" ? "【撤稿 / 失效】" : "") + Data.Text("title"); public string Type => Data.Text("type");
    public string TypeLabel => Labels.Type(Type);
    public string Identifier => Data.Text("doi", Data.Text("identifier"));
    public string DateLabel => Data.Text("dateValue", Data.Text("year", "年份未知"));
    public string People => Data["contributors"] is JsonArray people && people.Count > 0 ? string.Join("  ·  ", people.Items().Select(p => p.Text("name"))) : "未公开个人贡献名单";
    public string Footer => Data.Text("venue") + (Type == "PAPER" ? "   ·   " + (Data["citationCount"] == null ? "引用未知" : "引用 " + Data.Text("citationCount")) : "") + (Data.Flag("simulated") ? "   ·   模拟" : "");
    public string SearchIdentity => (Type == "PAPER" ? "DOI：" + Data.Text("doi", "未提供") + " · 开放：" + (Data.Text("oaStatus") switch { "OPEN" => "已知开放", "NOT_FOUND" => "未发现开放版本", _ => "未知" }) : Labels.Identifier(Data.Text("identifierType")) + "：" + Data.Text("identifier", "未提供") + " · 编号体系 / 辖区：" + Data.Text("authority", "未知")) + " · " + (Data.Text("lifecycleState") == "RETRACTED" ? "撤稿 / 失效" : "有效") + (Data.Flag("hasConflict") ? " · 有待复核来源冲突" : "");
    public string SearchAbstract => Data.Text("abstractSnippet") is { Length: > 0 } snippet ? "摘要：" + snippet : "摘要未提供";
    public string SearchMatchExplanation => Data.Text("expandedMatchQuery") is { Length: > 0 } query ? "术语扩展命中 · " + query : "";
    public string SearchProvenance => "主来源：" + Data.Text("primarySourceName", "未提供") + " · 来源更新时间：" + (Data.Number("sourceUpdatedAt") is > 0 and <= 253402300799999 ? DateTimeOffset.FromUnixTimeMilliseconds(Data.Number("sourceUpdatedAt")).LocalDateTime.ToString("yyyy-MM-dd HH:mm") : "未知或时间戳超出显示范围");
    public string ConfirmedRole => Labels.Role(Data.Text("contributionRole", ContributionRole));
    public string PersonalTags => Data.Text("personalTags");
    public string PersonalNote => Data.Text("personalNote");
    public long DisplayOrder => Data.Number("displayOrder");
    public string ContributionRole => Type switch { "PAPER" => "AUTHOR", "PATENT" => "INVENTOR", "PROJECT" => "PI", _ => "AWARDEE" };
}
public sealed class ClaimVm(JsonNode data)
{
    public JsonNode Data { get; } = data;
    public string Id => Data.Text("id"); public int Version => (int)Data.Number("version");
    public string KindLabel => Labels.Kind(Data.Text("kind")); public string StateLabel => Labels.State(Data.Text("state"));
    public string StageLabel => Data.Text("kind") switch { "CORRECTION" => "公共题录审核修订", "INDEX" => Labels.IndexState(Data.Text("processingState", "REVIEW_PENDING")), "SUPPLEMENT" => "非论文审核发布", "PORTAL_NEW" => "新建或关联学者", "INSTITUTION" => "机构资料审核", "IDENTITY" => "科研身份核验", "PORTAL" => "学者门户认领", "REVOKE" => "撤销关联", _ => "确认贡献" };
    public string TargetLabel => Data.Text("targetLabel"); public string ApplicantName => Data.Text("applicantName");
}
public sealed class ImportVm(JsonNode data)
{
    public string Id => data.Text("id");
    public string SourceName => data.Text("sourceName"); public string State => data.Text("state");
    public long Received => data.Number("received"); public long Inserted => data.Number("inserted");
    public long Duplicates => data.Number("duplicates"); public long Revision => data.Number("revision");
    public long Updated => data.Number("updated"); public long Unchanged => data.Number("unchanged"); public long Conflicts => data.Number("conflicts");
}
public static class Labels
{
    public static string IndexKind(string kind) => kind switch { "PAPER" => "单篇论文", "ISSUE" => "期次", "JOURNAL" => "期刊", "CONFERENCE" => "会议", _ => kind };
    public static string IndexState(string state) => state switch
    {
        "RESULT_UNAVAILABLE" => "收录结果已下线",
        "DRAFT" => "草稿", "REVIEW_PENDING" => "等待审核", "NEED_MORE_INFO" => "待补充材料", "WAITING" => "待采集", "RUNNING" => "采集中", "RETRYING" => "等待重试",
        "PARTIAL" => "部分完成，需核对或接续", "REVIEW_REQUIRED" => "来源冲突待复核", "NEEDS_SELECTION" => "候选成果待确认", "COMPLETED" => "已收录",
        "NO_DATA" => "无可用匹配", "FAILED" => "采集失败", "STOPPED" => "已停止", "REJECTED" => "已驳回", "WITHDRAWN" => "已撤回", "TASK_MISSING" => "任务记录异常", _ => "处理状态待核对"
    };
    public static string DateKind(string kind) => kind switch { "publication_date" => "出版时间", "grant_date" => "授权时间", "funding_year" => "资助年度", "award_year" => "奖励年度", _ => kind };
    public static string Precision(string precision) => precision switch { "year" => "年精度", "month" => "月精度", "day" => "日精度", _ => "精度未知" };
    public static string Identifier(string type) => type switch { "application_number" => "申请号", "approval_number" => "批准号", "award_project_number" => "奖励项目编号", _ => type };
    public static string Field(string field) => field switch { "grantEvidence" => "授权依据", "jurisdiction" => "司法辖区", "notice" => "资料说明", "projectCategory" => "项目类别", "awardName" => "奖项名称", "awardLevel" => "奖级", "recipientType" => "获奖对象类型", "completionUnitsRaw" => "公布完成单位（原文）", _ => field };
    public static string Type(string type) => type switch { "PAPER" => "论文", "PATENT" => "授权专利", "PROJECT" => "科研项目", "AWARD" => "获奖", _ => type };
    public static string Kind(string kind) => kind switch { "CORRECTION" => "公共题录纠错", "INDEX" => "论文补采申请", "SUPPLEMENT" => "非论文补录", "PORTAL_NEW" => "新建门户申请", "INSTITUTION" => "机构注册", "IDENTITY" => "科研身份核验", "PORTAL" => "门户认领", "OUTCOME" => "成果申领", "REVOKE" => "撤销成果关联", _ => kind };
    public static string State(string state) => state switch
    {
        "DRAFT" => "草稿", "PENDING_VERIFICATION" => "待验证", "VERIFYING" => "验证中", "PENDING_REVIEW" => "待审核",
        "NO_DATA" => "Crossref暂无数据", "UNDER_REVIEW" => "审核中", "NEED_MORE_INFO" => "待补充材料", "APPROVED" => "已通过", "REJECTED" => "已驳回", "WITHDRAWN" => "已撤回", _ => state
    };
    public static string Role(string role) => role switch { "USER" => "普通用户", "RESEARCHER" => "科研人员", "ADMIN" => "管理员", "AUTHOR" => "作者", "INVENTOR" => "发明人", "PI" => "负责人", "AWARDEE" => "完成人", _ => role };
}

public sealed class CrawlSourceVm(JsonNode data)
{
    public JsonNode Data { get; } = data;
    public string Id => Data.Text("id");
    public string Name => Data.Text("name", Data.Text("sourceName", Id));
    public string OutcomeType => Data.Text("outcomeType", Id == "crossref" ? "PAPER" : "");
    public string ScopeKind => Data.Text("scopeKind", Id == "crossref" ? "CROSSREF_WINDOW" : "");
    public bool IsBatch => ScopeKind == "REGISTERED_BATCH";
    public bool IsCrossref => ScopeKind == "CROSSREF_WINDOW";
    public bool IsOpenAlex => ScopeKind == "OPENALEX_SEARCH";
    public bool IsApi => IsCrossref || IsOpenAlex;
    public bool Deprecated => Data.Flag("deprecated");
    public bool Available => !Deprecated && (Data["available"] == null || Data.Flag("available"));
    public string UnavailableReason => Data.Text("deprecationReason") is { Length: > 0 } reason ? reason
        : Deprecated ? "该来源已弃用，仅保留既有成果和采集历史。" : "该来源当前不可用于新建任务或修改配置。";
    public bool SupportsIncremental => Available && IsCrossref && (Data["supportsIncremental"] == null ? Id == "crossref" : Data.Flag("supportsIncremental"));
    public bool SupportsSchedule => Available && IsApi && (Data["supportsSchedule"] == null ? IsCrossref : Data.Flag("supportsSchedule"));
    public string Label => Name + (OutcomeType.Length > 0 ? " · " + Labels.Type(OutcomeType) : "") + (Deprecated ? " · 已弃用" : "");
    public IReadOnlyList<CrawlBatchVm> Batches => Data["batches"] is JsonArray batches ? batches.Items().Select(item => new CrawlBatchVm(item)).ToList() : [];
}
public sealed class CrawlBatchVm(JsonNode data)
{
    public JsonNode Data { get; } = data;
    public string Id => Data.Text("id");
    public string Label => Data.Text("label", Id);
    public string Year => Data.Text("year");
    public string Url => Data.Text("url");
    public string ContentType => Data.Text("contentType");
}
public sealed class CrawlTaskVm(JsonNode data, CrawlSourceVm? source = null)
{
    public JsonNode Data { get; } = data;
    public string Id => Data.Text("id");
    public string SourceLabel => source?.Label ?? Data.Text("sourceId");
    public string StateLabel => Data.Flag("stopRequested") && Data.Text("state") == "RUNNING" ? "等待停止确认" : Data.Text("state") == "PENDING" && Data.Flag("runnable") ? "等待执行" : CrawlDisplay.State(Data.Text("state"));
    public string ModeLabel => Data.Text("mode") == "INCREMENTAL" ? "窗口增量" : Data.Text("batchId").Length > 0 ? "清单限量" : "限量采集";
    public string ScopeLabel => Data.Text("batchId") is { Length: > 0 } batchId
        ? source?.Batches.FirstOrDefault(batch => batch.Id == batchId)?.Label ?? batchId
        : Data.Text("sourceId") == "openalex" ? Data.Text("queryText") + " · 发表年 " + Data.Text("fromPublicationYear", "不限") + "–" + Data.Text("toPublicationYear", "不限")
        : Data.Text("doi") is { Length: > 0 } doi ? "DOI " + doi
        : string.Join(" · ", new[] { Data.Text("issn"), Data.Text("queryText"), Data.Text("fromDate") + " → " + Data.Text("untilDate") }.Where(value => value.Length > 0));
    public long Received => Data.Number("received"); public long Inserted => Data.Number("inserted"); public long Updated => Data.Number("updated");
    public long Unchanged => Data.Number("unchanged"); public long Conflicts => Data.Number("conflicts"); public long Excluded => Data.Number("excluded");
    public long Pages => Data.Number("committedPages");
}
public sealed class CrawlPageVm(JsonNode data)
{
    public JsonNode Data { get; } = data;
    public long Number => Data.Number("pageNo");
    public string Label => $"提交 {Number} · HTTP {Data.Number("httpStatus")} · 接收 {Data.Number("received")} · 可处理 {Data.Number("accepted")} · 隔离 {Data.Number("excluded")} · 版本 {Data.Number("revision")}";
}
public sealed class MetadataConflictVm(JsonNode data)
{
    public JsonNode Data { get; } = data;
    public string Title => Data.Text("title", Data.Text("workId"));
    public string SourceName => Data.Text("sourceName");
    public string StateLabel => Data.Text("state") switch { "OPEN" => "待复核", "ADOPTED" => "已采纳", "KEPT" => "保留当前", "REJECTED" => "已驳回", _ => Data.Text("state") };
    public string ReasonLabel => Data.Text("reason") switch
    {
        "SOURCE_IDENTITY_CONFLICT" => "来源强标识冲突", "CROSS_SOURCE_FIELD_CONFLICT" => "不同来源字段冲突",
        "MANUALLY_LOCKED_METADATA" => "主值已人工锁定", "MISSING_SOURCE_UPDATE_TIME" => "缺少来源更新时间",
        "STALE_SOURCE_OBSERVATION" => "较旧来源观测", "SAME_TIME_DIFFERENT_CONTENT" => "同一时间内容不同",
        "PARSER_RULE_CHANGED" => "解析规则变化需复核", _ => Data.Text("reason")
    };
}
public static class CrawlDisplay
{
    public static string State(string state) => state switch
    {
        "PENDING" => "待启动", "RUNNING" => "运行中", "RETRYING" => "等待重试", "SUCCESS" => "已完成", "FAILED" => "失败", "STOPPED" => "已停止", "" => "—", _ => state
    };
    public static string Completion(string reason) => reason switch
    {
        "SOURCE_DEPRECATED" => "来源已弃用，历史记录保留",
        "LIMIT_REACHED" => "达到设定条数，限量任务结束", "SOURCE_EXHAUSTED" => "来源范围已扫描完成", "DOI_COMPLETED" => "单篇 DOI 已完成",
        "" => "尚未结束", _ => reason
    };
    public static string Time(JsonNode node, string key)
    {
        long value = node.Number(key);
        if (value <= 0) return "—";
        try { return DateTimeOffset.FromUnixTimeMilliseconds(value).ToLocalTime().ToString("yyyy-MM-dd HH:mm:ss"); }
        catch (ArgumentOutOfRangeException) { return "—"; }
    }
}
