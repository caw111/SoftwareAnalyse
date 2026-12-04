using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void NewSupplement(object sender, RoutedEventArgs e) => await Run(() => ShowSupplementEditor());
    private async void InspectSupplement(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        if (MyClaims.SelectedItem is not ClaimVm claim || claim.Data.Text("kind") != "SUPPLEMENT") throw new InvalidOperationException("请选择非论文补录申请。");
        await ShowSupplementEditor(claim.Id);
    });
    private static readonly Dictionary<string, string> SupplementFields = new()
    {
        ["grantEvidence"] = "授权依据 *", ["applicationDate"] = "申请日（YYYY-MM-DD，可空）", ["publicationNumber"] = "公开号", ["grantPublicationNumber"] = "授权公告号",
        ["applicants"] = "申请人 *（每行一个）", ["patentees"] = "权利人（每行一个）", ["ipc"] = "IPC分类（每行一个）", ["legalStatus"] = "当前权利状态（缺证据填“未核验当前法律状态”）", ["legalStatusCheckedAt"] = "权利状态核验日（YYYY-MM-DD）",
        ["projectCategory"] = "项目类别", ["startDate"] = "计划开始日（YYYY-MM-DD）", ["endDate"] = "计划结束日（YYYY-MM-DD）", ["hostInstitutionName"] = "依托单位原文名称",
        ["awardName"] = "奖项名称", ["level"] = "奖励等级", ["category"] = "奖励类别", ["awardingBody"] = "授奖机构", ["awardeeInstitutions"] = "正式公布的完成单位（每行一个）", ["nominators"] = "提名者（每行一个，与完成单位区分）"
    };
    private static string[] SupplementList(string text) => text.Split(['\n', ';', '；'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).Distinct().ToArray();
    private static string[] TypeFields(string type) => type switch
    {
        "PATENT" => ["grantEvidence", "applicationDate", "publicationNumber", "grantPublicationNumber", "applicants", "patentees", "ipc", "legalStatus", "legalStatusCheckedAt"],
        "PROJECT" => ["projectCategory", "startDate", "endDate", "hostInstitutionName"],
        _ => ["awardName", "level", "category", "awardingBody", "awardeeInstitutions", "nominators"]
    };
    private static bool SupplementListField(string field) => field is "applicants" or "patentees" or "ipc" or "awardeeInstitutions" or "nominators";
    private async Task ShowSupplementEditor(string? id = null)
    {
        RequireAccount("RESEARCHER");
        var claim = id == null ? null : await api.Get("api/claims/" + id);
        var work = claim?["supplement"]?["work"];
        bool editable = claim == null || claim.Text("state") is "DRAFT" or "NEED_MORE_INFO";
        var editor = new RequestEditor(this, "非论文补录申请", "专利、项目、获奖草稿经来源核验和审核后公开。论文请使用补采申请。人员角色与机构分别保存，缺少授权日期时可留空，不能用网页发布日期代替。\n" +
            (claim == null ? "" : Labels.State(claim.Text("state")) + " · " + claim.Text("reason") + "\n公开成果ID：" + claim["supplement"]?.Text("approvedWorkId", "待审核")), editable);
        var type = new ComboBox { ItemsSource = new[] { new ReferenceItem("PATENT", "专利"), new ReferenceItem("PROJECT", "项目"), new ReferenceItem("AWARD", "获奖") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", IsEnabled = editable };
        type.SelectedValue = work?.Text("type") ?? "PATENT"; editor.AddField("成果类型 *", type);
        var title = editor.TextField("成果名称 *", work?.Text("title") ?? "", 1000, editable);
        var date = editor.TextField("成果时间（专利：授权时间，可空；项目/获奖：资助/奖励年度YYYY）", work?.Text("date") ?? "", 10, editable);
        var identifier = editor.TextField("实际编号或来源行编号 *（保留前导零）", work?.Text("identifier") ?? "", 200, editable);
        var identifierType = new ComboBox { DisplayMemberPath = "Name", SelectedValuePath = "Id", IsEnabled = editable };
        editor.AddField("编号的实际类型 *", identifierType);
        var authority = editor.TextField("司法辖区 / 资助机构 / 奖励体系 *", work?.Text("authority") ?? "", 200, editable);
        var sourceKey = editor.TextField("来源记录标识 *（编号或来源页面加行号）", work?.Text("sourceKey") ?? "", 200, editable);
        var sourceUrl = editor.TextField("可追溯的公开来源 *（http:// 或 https://）", work?.Text("sourceUrl") ?? "", 2000, editable);
        var abstractText = editor.TextField("摘要 / 说明", work?.Text("abstractText") ?? "", 16000, editable, true);
        var contributors = editor.TextField("来源贡献人（每行：姓名 | 学者ID，可空 | 发生时机构ID，可空；专利为发明人，项目为负责人，奖励为完成人）",
            work?["contributors"] is JsonArray people ? string.Join("\n", people.Items().Select(item => item.Text("name") + " | " + item.Text("scholarId") + " | " + item.Text("institutionId"))) : "", 12000, editable, true);
        var reference = await api.Get("api/reference");
        var choices = reference["institutions"]!.Items().Where(item => item.Text("state", "ACTIVE") == "ACTIVE" && item.Text("canonicalId", item.Text("id")) == item.Text("id")).Select(item => new ReferenceItem(item.Text("id"), item.Text("name"))).ToList();
        if (work?["institutionIds"] is JsonArray originalIds) foreach (var original in originalIds.Items()) { string oldId = original.ToString(); if (choices.All(item => item.Id != oldId)) choices.Add(new ReferenceItem(oldId, oldId + "（原材料机构；已停用或归并，保存须明确改选）")); }
        var institutions = new ListBox { ItemsSource = choices, DisplayMemberPath = "Name", SelectionMode = SelectionMode.Multiple, Height = 110, IsEnabled = editable };
        var chosen = work?["institutionIds"] is JsonArray ids ? ids.Select(item => item!.GetValue<string>()).ToHashSet() : [];
        foreach (var item in institutions.Items.OfType<ReferenceItem>()) if (chosen.Contains(item.Id)) institutions.SelectedItems.Add(item);
        editor.AddField("来源已确认的成果机构（可多选；项目依托单位、奖励完成单位与人员分开）", institutions);
        var fields = editor.TextField("领域（每行一个，可空）", work?["fields"] is JsonArray tags ? string.Join("\n", tags.Select(item => item!.GetValue<string>())) : "", 2000, editable, true);
        var simulated = new CheckBox { Content = "模拟成果", IsChecked = work?.Flag("simulated") ?? DataScope == "demo", IsEnabled = editable }; editor.AddField("数据类型", simulated);
        var specialized = new StackPanel(); editor.AddField("类型专属资料", new GroupBox { Content = specialized });
        var specializedInputs = new Dictionary<string, TextBox>();
        string previousType = "";
        void FillType()
        {
            string value = SelectedId(type); specialized.Children.Clear(); specializedInputs.Clear();
            identifierType.ItemsSource = value switch
            {
                "PATENT" => new[] { new ReferenceItem("application_number", "申请号（申请实体）") },
                "PROJECT" => [new("approval_number", "正式批准号"), new("scientific_department_number", "科学部编号"), new("source_number", "来源编号 / 行号")],
                _ => [new ReferenceItem("award_project_number", "奖励项目编号"), new("source_number", "来源编号 / 行号")]
            };
            identifierType.SelectedValue = previousType == "" && work != null ? work.Text("identifierType") : value == "PATENT" ? "application_number" : "source_number";
            foreach (string key in TypeFields(value))
            {
                JsonNode? original = previousType == "" ? work?["details"]?[key] : null;
                string text = original is JsonArray list ? string.Join("\n", list.Select(item => item!.GetValue<string>())) : original?.ToString() ?? (key == "legalStatus" ? "未核验当前法律状态" : "");
                specialized.Children.Add(new TextBlock { Text = SupplementFields[key], TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 6, 0, 4) });
                var box = new TextBox { Text = text, MaxLength = SupplementListField(key) ? 4000 : 2000, IsReadOnly = !editable, Height = SupplementListField(key) ? 65 : 36, AcceptsReturn = SupplementListField(key), TextWrapping = TextWrapping.Wrap, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
                System.Windows.Automation.AutomationProperties.SetName(box, SupplementFields[key]); specialized.Children.Add(box); specializedInputs[key] = box;
            }
            if (previousType != "" && previousType != value) ShowMessage("已保留共同字段，类型专属资料已清空，请按新类型核对人员角色、编号及时间。");
            previousType = value;
        }
        type.SelectionChanged += (_, _) => FillType(); FillType();
        var evidence = editor.TextField("核验依据 *（仅本人和审核员可见）", claim?.Text("evidence") ?? "", 8000, editable, true);
        editor.SaveAction = async () =>
        {
            string kind = SelectedId(type), role = kind == "PATENT" ? "INVENTOR" : kind == "PROJECT" ? "PI" : "AWARDEE";
            var people = contributors.Text.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).Select(line =>
            {
                var parts = line.Split('|', StringSplitOptions.TrimEntries);
                if (parts.Length > 3 || parts[0] == "") throw new InvalidOperationException("人员每行请按“姓名 | 学者ID | 机构ID”填写，可空项保留分隔符。");
                return new { name = parts[0], scholarId = parts.Length > 1 ? parts[1] : "", institutionId = parts.Length > 2 ? parts[2] : "", role };
            }).ToArray();
            var extra = new Dictionary<string, object>();
            foreach (var pair in specializedInputs) if (!string.IsNullOrWhiteSpace(pair.Value.Text)) extra[pair.Key] = SupplementListField(pair.Key) ? SupplementList(pair.Value.Text) : pair.Value.Text.Trim();
            var record = new { type = kind, title = title.Text, date = date.Text.Trim(), identifier = identifier.Text.Trim(), identifierType = SelectedId(identifierType), authority = authority.Text.Trim(),
                sourceKey = sourceKey.Text.Trim(), sourceUrl = sourceUrl.Text.Trim(), abstractText = abstractText.Text, venue = "", oaStatus = "UNKNOWN", simulated = simulated.IsChecked == true,
                contributors = people, institutionIds = institutions.SelectedItems.OfType<ReferenceItem>().Select(item => item.Id).ToArray(), fields = SupplementList(fields.Text), details = extra };
            var details = new { work = record, evidence = evidence.Text };
            var result = id == null ? await api.Post("api/outcome-applications", details) : await api.Post("api/outcome-applications/" + id, new { version = claim!.Number("version"), details });
            id = result.Text("id");
        };
        if (editor.ShowDialog() != true) return;
        claimsPage = 0; SwitchPage(6); await LoadMine();
        MyClaims.SelectedItem = MyClaims.Items.OfType<ClaimVm>().FirstOrDefault(item => item.Id == id);
        ShowMessage("补录草稿已保存，请提交审核。发布成功后可以另行申请确认本人贡献。");
    }
    private static string WorkSummary(JsonNode work)
    {
        string people = work["contributors"] is JsonArray contributors ? string.Join("\n", contributors.Items().Select(item => $"{item.Text("name")} · {Labels.Role(item.Text("role"))} · 人员ID {item.Text("scholarId")} · 发生时机构 {item.Text("institutionId")}")) : "";
        string extra = work["details"] is JsonObject details ? string.Join("\n", details.Where(pair => SupplementFields.ContainsKey(pair.Key)).Select(pair => SupplementFields[pair.Key] + "：" + (pair.Value is JsonArray list ? string.Join("；", list.Select(item => item?.ToString())) : pair.Value?.ToString()))) : "";
        return $"\n{Labels.Type(work.Text("type"))} · {work.Text("title")}\n时间：{work.Text("date", "未知")} · 编号：{work.Text("identifier")}（{Labels.Identifier(work.Text("identifierType"))}）\n主管/资助/奖励体系：{work.Text("authority")}\n来源：{work.Text("sourceUrl")}\n人员角色：\n{people}\n成果机构ID：{(work["institutionIds"] is JsonArray organizations ? string.Join("、", organizations.Select(item => item?.ToString())) : "")}\n{extra}\n";
    }
    private static string SupplementSummary(JsonNode data) => data["supplement"]?["work"] is JsonNode work ? WorkSummary(work) + "公开成果ID：" + data["supplement"]!.Text("approvedWorkId", "待审核") + "\n疑似重复（请逐项核对）：\n" + (data["supplement"]?["possibleDuplicates"] is JsonArray possible ? string.Join("\n", possible.Items().Select(item => item.Text("id") + " · " + item.Text("title") + " · " + item.Text("identifier"))) : "") + "\n" : "";
}
