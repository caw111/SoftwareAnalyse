using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void InspectCorrection(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        if (MyClaims.SelectedItem is not ClaimVm claim || claim.Data.Text("kind") != "CORRECTION") throw new InvalidOperationException("请选择纠错申请。");
        await ShowCorrectionEditor(claim.Data.Text("targetId"), claim.Id);
    });
    private async void AdminReviseWork(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        RequireAccount("ADMIN"); if (AdminWorks.SelectedItem is not WorkVm work) throw new InvalidOperationException("请选择要修订的成果。");
        await ShowCorrectionEditor(work.Id); adminRevision = null; await LoadAdminCatalog();
    });
    private async void AdminLockWork(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        RequireAccount("ADMIN"); if (AdminWorks.SelectedItem is not WorkVm work) throw new InvalidOperationException("请选择成果。");
        var template = await api.Get("api/works/" + work.Id + "/correction-template"); bool locked = !template.Flag("locked");
        string? reason = Prompt(locked ? "锁定公共记录" : "解除人工锁定", "请填写核验依据。锁定后来源差异进入冲突队列，解除后恢复原采集更新规则。");
        if (reason == null) return;
        await api.Post("api/admin/works/" + work.Id + "/lock", new { baseRevision = template.Number("baseRevision"), locked, reason }); ShowMessage(locked ? "公共记录已锁定。" : "已解除人工锁定。");
    });
    private async void AdminWorkHistory(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        RequireAccount("ADMIN"); if (AdminWorks.SelectedItem is not WorkVm work) throw new InvalidOperationException("请选择成果。");
        var history = await api.Get("api/admin/works/" + work.Id + "/changes");
        var viewer = new Window { Owner = this, Icon = Icon, Title = "公共修订前后与依据", Width = 850, Height = 700, MaxHeight = SystemParameters.WorkArea.Height - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        viewer.Content = new TextBox { Text = history.Items().Any() ? string.Join("\n\n----------------\n", history.Items().Select(item => $"修订 {item.Number("baseRevision")} → {item.Number("publishedRevision")} · {DisplayTime(item, "createdAt")}\n操作者 {item.Text("actorId")}\n依据：{item.Text("reason")}\n来源：{item.Text("evidenceUrl")}\n修改前：\n" + MetadataSummary(JsonNode.Parse(item.Text("beforeJson"))!) + "\n修改后：\n" + MetadataSummary(JsonNode.Parse(item.Text("afterJson"))!))) : "尚无人工公开修订，原始来源证据仍可从成果详情查看。", IsReadOnly = true, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, VerticalContentAlignment = VerticalAlignment.Top, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Margin = new Thickness(20) }; viewer.ShowDialog();
    });
    private static string MetadataSummary(JsonNode work) => WorkSummary(work) + "\nDOI：" + work.Text("doi") + "\n载体：" + work.Text("venue") + "\n摘要：" + work.Text("abstractText") + "\n引用数：" + work.Text("citationCount", "未知") + " · " + work.Text("citationSource") + "\n开放状态：" + work.Text("oaStatus") + "\n领域：" + (work["fields"] is JsonArray fields ? string.Join("、", fields.Select(field => field?.ToString())) : "") + "\n";
    private static string CorrectionSummary(JsonNode data) => data["correction"] is JsonNode correction
        ? $"\n纠错目标：{correction.Text("workId")} · 提案基准 {correction.Number("baseRevision")} · 当前修订 {correction.Number("currentRevision")}\n核验来源：{correction.Text("evidenceUrl")}\n修订提案：\n" + MetadataSummary(correction["proposal"]!) + "\n当前公开资料：\n" + MetadataSummary(correction["current"]!) : "";
    private async Task ShowCorrectionEditor(string workId, string? claimId = null)
    {
        RequireAccount(); if (!IsAdmin) RequireAccount("RESEARCHER");
        var claim = claimId == null ? null : await api.Get("api/claims/" + claimId);
        var template = await api.Get("api/works/" + workId + "/correction-template");
        var correction = claim?["correction"];
        long baseRevision = correction?.Number("baseRevision") ?? template.Number("baseRevision");
        var work = (correction?["proposal"] ?? template["work"]!).DeepClone();
        bool editable = claim == null || claim.Text("state") is "DRAFT" or "NEED_MORE_INFO";
        var editor = new RequestEditor(this, IsAdmin ? "管理员公开修订" : "公共成果纠错申请",
            "修改提案经审核后发布，原始来源和旧目录版本继续保留。依据和审核意见将记录在受控历史中；这不会改变个人贡献授权。\n" +
            $"成果 {workId} · 基准修订 {baseRevision} · 最新修订 {template.Number("baseRevision")}\n" + (claim == null ? "" : Labels.State(claim.Text("state")) + " · " + claim.Text("reason")), editable);
        var title = editor.TextField("修订后成果名称 *", work.Text("title"), 1000, editable);
        var date = editor.TextField("成果时间（保留原业务含义和精度，可空）", work.Text("date"), 10, editable);
        var doi = editor.TextField("DOI（仅论文）", work.Text("doi"), 300, editable && work.Text("type") == "PAPER");
        var identifier = editor.TextField("编号（保留前导零）", work.Text("identifier"), 200, editable && work.Text("type") != "PAPER");
        var authority = editor.TextField("主管 / 资助 / 奖励体系", work.Text("authority"), 200, editable && work.Text("type") != "PAPER");
        var venue = editor.TextField("发表载体 / 公告名称", work.Text("venue"), 300, editable);
        var abstractText = editor.TextField("摘要 / 说明", work.Text("abstractText"), 16000, editable, true);
        var people = editor.TextField("贡献人（每行：姓名 | 已确认学者ID，可空 | 发生时机构ID，可空）",
            string.Join("\n", work["contributors"]!.Items().Select(person => person.Text("name") + " | " + person.Text("scholarId") + " | " + person.Text("institutionId"))), 16000, editable, true);
        var institutions = editor.TextField("成果机构ID（每行一个，仅填写有来源的已注册机构）", string.Join("\n", work["institutionIds"]!.AsArray().Select(item => item!.ToString())), 2000, editable, true);
        var fields = editor.TextField("领域（每行一个，按有依据的分类填写）", string.Join("\n", work["fields"]!.AsArray().Select(item => item!.ToString())), 2000, editable, true);
        var cited = editor.TextField("引用数（论文可填非负整数，空白表示未知）", work.Text("citationCount"), 12, editable && work.Text("type") == "PAPER");
        var citationSource = editor.TextField("引用数据来源", work.Text("citationSource"), 200, editable && work.Text("type") == "PAPER");
        var oa = new ComboBox { ItemsSource = new[] { new ReferenceItem("UNKNOWN", "未知"), new ReferenceItem("OPEN", "已知开放"), new ReferenceItem("NOT_FOUND", "未发现开放版本") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", IsEnabled = editable && work.Text("type") == "PAPER", SelectedValue = work.Text("oaStatus") }; editor.AddField("开放获取状态", oa);
        Action savePaperAccess = AddPaperAccessEditor(editor, work, editable);
        var detailInputs = new Dictionary<string, TextBox>();
        if (work["details"] is JsonObject extras)
            foreach (string key in TypeFields(work.Text("type")))
            {
                if (work.Text("type") == "PAPER") break;
                string value = extras[key] is JsonArray list ? string.Join("\n", list.Select(item => item?.ToString())) : extras[key]?.ToString() ?? "";
                detailInputs[key] = editor.TextField(SupplementFields[key], value, SupplementListField(key) ? 8000 : 2000, editable, SupplementListField(key));
            }
        var source = editor.TextField("修订核验来源 *（http:// 或 https://）", correction?.Text("evidenceUrl") ?? work.Text("sourceUrl"), 2048, editable);
        var evidence = editor.TextField(IsAdmin ? "修订依据 *" : "私有纠错说明与证据 *", claim?.Text("evidence") ?? "", IsAdmin ? 2000 : 8000, editable, true);
        var rebase = new CheckBox { Content = "已逐项核对最新公开资料，按最新修订提交（请先合并所有新变化）", IsEnabled = editable, Visibility = baseRevision == template.Number("baseRevision") ? Visibility.Collapsed : Visibility.Visible };
        editor.AddField("版本复核", rebase);
        var locked = new CheckBox { Content = "修订后锁定公共记录，后续来源差异进入复核", IsChecked = true, IsEnabled = editable, Visibility = IsAdmin ? Visibility.Visible : Visibility.Collapsed }; editor.AddField("人工保护", locked);
        editor.SaveAction = async () =>
        {
            if (rebase.IsChecked == true) baseRevision = template.Number("baseRevision");
            work["title"] = title.Text; work["date"] = date.Text.Trim(); work["doi"] = doi.Text.Trim(); work["identifier"] = identifier.Text.Trim(); work["authority"] = authority.Text.Trim(); work["venue"] = venue.Text; work["abstractText"] = abstractText.Text;
            string role = work.Text("type") == "PAPER" ? "AUTHOR" : work.Text("type") == "PATENT" ? "INVENTOR" : work.Text("type") == "PROJECT" ? "PI" : "AWARDEE";
            var original = work["contributors"]!.Items().ToList(); var members = new JsonArray();
            foreach (string line in people.Text.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
            {
                var parts = line.Split('|', StringSplitOptions.TrimEntries); if (parts.Length > 3 || parts[0] == "") throw new InvalidOperationException("请按姓名 | 学者ID | 机构ID填写贡献人。");
                string scholar = parts.Length > 1 ? parts[1] : "", institution = parts.Length > 2 ? parts[2] : "";
                var old = original.FirstOrDefault(person => person.Text("name") == parts[0] && person.Text("scholarId") == scholar && person.Text("institutionId") == institution)
                    ?? original.FirstOrDefault(person => person.Text("name") == parts[0] && person.Text("scholarId") == scholar);
                if (old != null) original.Remove(old);
                members.Add(new JsonObject { ["name"] = parts[0], ["scholarId"] = scholar, ["institutionId"] = institution, ["role"] = role, ["orcid"] = old?.Text("orcid") ?? "", ["rawAffiliations"] = old?["rawAffiliations"]?.DeepClone() ?? new JsonArray(), ["affiliationMatches"] = old?["affiliationMatches"]?.DeepClone() ?? new JsonArray() });
            }
            work["contributors"] = members; work["institutionIds"] = new JsonArray(SupplementList(institutions.Text).Select(item => (JsonNode?)JsonValue.Create(item)).ToArray()); work["fields"] = new JsonArray(SupplementList(fields.Text).Select(item => (JsonNode?)JsonValue.Create(item)).ToArray());
            int? count = null; if (!string.IsNullOrWhiteSpace(cited.Text)) { if (!int.TryParse(cited.Text, out int value) || value < 0) throw new InvalidOperationException("引用数须为非负整数或空白。"); count = value; }
            work["citationCount"] = count.HasValue ? JsonValue.Create(count.Value) : null; work["citationSource"] = citationSource.Text; work["oaStatus"] = SelectedId(oa);
            savePaperAccess();
            foreach (var pair in detailInputs) work["details"]![pair.Key] = SupplementListField(pair.Key) ? new JsonArray(SupplementList(pair.Value.Text).Select(item => (JsonNode?)JsonValue.Create(item)).ToArray()) : JsonValue.Create(pair.Value.Text.Trim());
            if (IsAdmin) await api.Post("api/admin/works/" + workId + "/revision", new { baseRevision, work, reason = evidence.Text, evidenceUrl = source.Text.Trim(), locked = locked.IsChecked == true });
            else
            {
                var details = new { workId, baseRevision, proposal = work, evidenceUrl = source.Text.Trim(), evidence = evidence.Text };
                var saved = claimId == null ? await api.Post("api/correction-applications", details) : await api.Post("api/correction-applications/" + claimId, new { version = claim!.Number("version"), details }); claimId = saved.Text("id");
            }
        };
        if (editor.ShowDialog() != true) return;
        if (!IsAdmin) { claimsPage = 0; SwitchPage(6); await LoadMine(); MyClaims.SelectedItem = MyClaims.Items.OfType<ClaimVm>().FirstOrDefault(item => item.Id == claimId); ShowMessage("纠错草稿已保存，请提交审核。"); }
        else ShowMessage("有依据的公开修订已发布，旧目录仍可读取。");
    }
    private async void ResolveQualityConflict(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        RequireAccount("ADMIN"); if (QualityConflicts.SelectedItem is not MetadataConflictVm selected) throw new InvalidOperationException("请选择一条冲突。");
        var data = await api.Get("api/admin/quality/conflicts/" + selected.Data.Text("id"));
        var dialog = new Window { Title = "来源冲突比较与裁决", Owner = this, Icon = Icon, Width = 1000, Height = 740, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new DockPanel { Margin = new Thickness(20) };
        var bottom = new StackPanel(); DockPanel.SetDock(bottom, Dock.Bottom); root.Children.Add(bottom);
        var reason = new TextBox { MaxLength = 2000, Height = 60, TextWrapping = TextWrapping.Wrap }; bottom.Children.Add(Text("裁决依据（必填）；来源提案过期后不能直接采纳。", 12)); bottom.Children.Add(reason);
        var locked = new CheckBox { Content = "处理后锁定记录，防止来源自动覆盖", IsChecked = true, Margin = new Thickness(0, 8, 0, 8) }; bottom.Children.Add(locked);
        var actions = new WrapPanel(); bottom.Children.Add(actions); var error = Text("", 12, false, "#A54B35"); bottom.Children.Add(error);
        var columns = new Grid(); columns.ColumnDefinitions.Add(new ColumnDefinition()); columns.ColumnDefinitions.Add(new ColumnDefinition()); root.Children.Add(columns);
        TextBox Side(string text) => new() { Text = text, IsReadOnly = true, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, VerticalContentAlignment = VerticalAlignment.Top, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Margin = new Thickness(4) };
        var current = Side("当前修订 " + data.Number("currentRevision") + "\n" + MetadataSummary(data["current"]!)); var candidate = Side("提案基准 " + data.Number("observedWorkRevision") + "\n来源：" + data["source"]!.Text("sourceName") + "\n" + data["source"]!.Text("sourceUrl") + "\n" + MetadataSummary(data["candidate"]!));
        columns.Children.Add(current); Grid.SetColumn(candidate, 1); columns.Children.Add(candidate); bool saving = false;
        foreach (var choice in new[] { ("ADOPT", "采纳提案"), ("KEEP", "保留当前"), ("REJECT", "驳回提案") })
        {
            var button = new Button { Content = choice.Item2, IsEnabled = data.Text("state") == "OPEN" }; actions.Children.Add(button);
            button.Click += async (_, _) =>
            {
                if (saving) return; saving = true; root.IsEnabled = false;
                try { if (string.IsNullOrWhiteSpace(reason.Text)) throw new InvalidOperationException("请填写核验依据。"); await api.Post("api/admin/quality/conflicts/" + data.Text("id"), new { version = data.Number("version"), baseRevision = data.Number("currentRevision"), action = choice.Item1, reason = reason.Text, locked = locked.IsChecked == true }); saving = false; dialog.DialogResult = true; }
                catch (Exception ex) { error.Text = ex.Message; } finally { saving = false; root.IsEnabled = true; }
            };
        }
        dialog.Closing += (_, args) => { if (saving) args.Cancel = true; }; dialog.Content = root;
        if (dialog.ShowDialog() == true) { await LoadQuality(); adminRevision = null; ShowMessage("冲突裁决已保存。"); }
    });
}
