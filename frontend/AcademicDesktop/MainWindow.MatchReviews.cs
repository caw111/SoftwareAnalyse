using System.Text.Json;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private sealed record MatchItem(JsonNode Data, string Label) { public override string ToString() => Label; }
    private static string MatchJson(JsonNode? value) => value?.ToJsonString(new JsonSerializerOptions { WriteIndented = true, Encoder = System.Text.Encodings.Web.JavaScriptEncoder.Create(System.Text.Unicode.UnicodeRanges.All) }) ?? "无";
    private static string MatchKind(string kind) => kind == "PERSON" ? "人物" : "机构";
    private static string MatchSourceSummary(JsonNode source) => $"来源姓名：{source.Text("name")} · 角色：{Labels.Role(source.Text("role"))}\nORCID：{source.Text("orcid", "未提供")}\n全部来源机构：{string.Join("；", source["rawAffiliations"]!.AsArray().Select(s => s?.ToString()))}\n已匹配 {source["affiliationMatches"]!.AsArray().Count} 条；尚未匹配 {source["unmatchedAffiliations"]!.AsArray().Count} 条";
    private static string MatchTargetSummary(string kind, JsonNode target) => kind == "PERSON"
        ? $"{target.Text("name")} · 独立ID {target.Text("id")}\n当前机构：{target.Text("institutionName", "未知")}（不能据此推断历史署名）\n门户ORCID：{target.Text("orcid", "未提供")} · 来源ORCID：{MatchJson(target["sourceOrcids"])}\n核验页面：{target.Text("sourceUrl", "未提供")}"
        : $"{target.Text("name")} · 独立ID {target.Text("id")}\n英文名：{target.Text("englishName", "未提供")} · 国家/地区：{target.Text("country", "未提供")}\nROR：{target.Text("rorId", "未提供")}\n官网：{target.Text("website", "未提供")} · 邮箱域：{target.Text("emailDomain", "未提供")}";
    private async Task ShowMatchReviews()
    {
        RequireAccount("ADMIN");
        var viewer = new Window { Owner = this, Icon = Icon, Style = (Style)FindResource(typeof(Window)), Title = "人物与机构署名复核", Width = 1000, Height = 740, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new DockPanel { Margin = new Thickness(20) }; viewer.Content = root;
        var top = new StackPanel(); DockPanel.SetDock(top, Dock.Top); root.Children.Add(top);
        top.Children.Add(Text("候选只供核查。按独立目标 ID、历史署名与证据逐条采纳；不会授予门户或成果确认权限。", 13));
        var filters = new WrapPanel(); top.Children.Add(filters);
        var kind = new ComboBox { Width = 110, ItemsSource = new[] { new ReferenceItem("PERSON", "人物"), new ReferenceItem("INSTITUTION", "机构") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0 }; filters.Children.Add(kind);
        var state = new ComboBox { Width = 140, ItemsSource = new[] { new ReferenceItem("OPEN", "待复核"), new ReferenceItem("ADOPTED", "已采纳"), new ReferenceItem("KEPT", "保留未匹配"), new ReferenceItem("REJECTED", "已驳回"), new ReferenceItem("", "全部状态") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0 }; filters.Children.Add(state);
        var work = new TextBox { Width = 280, MaxLength = 36 }; AutomationProperties.SetName(work, "按成果ID筛选来源"); filters.Children.Add(work);
        var reload = new Button { Content = "加载署名与复核队列" }; filters.Children.Add(reload);
        var status = Text("", 12); DockPanel.SetDock(status, Dock.Bottom); root.Children.Add(status);
        var buttons = new WrapPanel(); DockPanel.SetDock(buttons, Dock.Bottom); root.Children.Add(buttons);
        var previous = new Button { Content = "上一页" }; var next = new Button { Content = "下一页" }; var create = new Button { Content = "选择独立目标并建立提案" }; var inspect = new Button { Content = "比较资料与裁决" };
        foreach (var button in new[] { previous, next, create, inspect }) buttons.Children.Add(button);
        var sources = new ListBox(); var reviews = new ListBox(); AutomationProperties.SetAutomationId(sources, "MatchSources"); AutomationProperties.SetAutomationId(reviews, "MatchReviews");
        AutomationProperties.SetAutomationId(kind, "MatchKind"); AutomationProperties.SetAutomationId(state, "MatchState");
        var tabs = new TabControl(); tabs.Items.Add(new TabItem { Header = "来源署名（机构含已匹配与残留）", Content = sources }); tabs.Items.Add(new TabItem { Header = "复核提案和历史", Content = reviews }); root.Children.Add(tabs);
        int sourcePage = 0, reviewPage = 0; long sourceTotal = 0, reviewTotal = 0; bool saving = false; string loadedKind = "PERSON";
        async Task Load()
        {
            string selection = SelectedId(kind), query = "kind=" + selection + "&page=";
            var source = await api.Get("api/admin/matches/sources?" + query + sourcePage + "&size=20&workId=" + Uri.EscapeDataString(work.Text.Trim()));
            var queue = await api.Get("api/admin/matches?" + query + reviewPage + "&size=20&state=" + SelectedId(state));
            loadedKind = selection; sourceTotal = source.Number("total"); reviewTotal = queue.Number("total");
            sources.ItemsSource = source["items"]!.Items().Select(row => new MatchItem(row, $"{row.Text("title")}\n{row.Text("workId")} · 贡献位置 {row.Number("position")} · {row.Text("name")} · {(row.Flag("simulated") ? "模拟" : "真实")} · 修订 {row.Number("baseRevision")}\n来源机构：{string.Join("；", row["rawAffiliations"]!.AsArray().Select(s => s?.ToString()))}\n待匹配机构 {row["unmatchedAffiliations"]!.AsArray().Count} 条；已记录映射 {row["affiliationMatches"]!.AsArray().Count} 条")).ToList();
            reviews.ItemsSource = queue["items"]!.Items().Select(row => new MatchItem(row, $"{MatchKind(row.Text("kind"))} · {row.Text("state")} · {row.Text("title")}\n{row.Text("aliasText")} → {row.Text("targetId")} · 贡献位置 {row.Number("contributorPosition")} · 提案 {row.Text("id")} · 版本 {row.Number("version")}")).ToList();
            UpdatePage();
        }
        void UpdatePage()
        {
            bool source = tabs.SelectedIndex == 0; int page = source ? sourcePage : reviewPage; long total = source ? sourceTotal : reviewTotal;
            status.Text = $"{(source ? "来源署名" : "复核提案")} {total} 条 · 第 {page + 1}/{Math.Max(1, (total + 19) / 20)} 页 · 每页20条。多机构原文逐条复核。";
            previous.IsEnabled = page > 0; next.IsEnabled = (long)(page + 1) * 20 < total && (long)(page + 1) * 20 < 10000; create.IsEnabled = source; inspect.IsEnabled = !source;
        }
        async Task Work(Func<Task> operation)
        {
            if (saving) return; saving = true; root.IsEnabled = false;
            try { await operation(); } catch (Exception ex) { status.Text = ex.Message; } finally { saving = false; root.IsEnabled = true; }
        }
        async Task Move(int delta, bool reset = false)
        {
            int oldSource = sourcePage, oldReview = reviewPage;
            try { if (reset) sourcePage = reviewPage = 0; else if (tabs.SelectedIndex == 0) sourcePage += delta; else reviewPage += delta; await Load(); }
            catch { sourcePage = oldSource; reviewPage = oldReview; throw; }
        }
        reload.Click += async (_, _) => await Work(() => Move(0, true));
        previous.Click += async (_, _) => await Work(() => Move(-1));
        next.Click += async (_, _) => await Work(() => Move(1));
        create.Click += async (_, _) => await Work(async () => { if (sources.SelectedItem is not MatchItem selected) throw new InvalidOperationException("请选择一条具体来源署名。"); string? id = await CreateMatchReview(viewer, loadedKind, selected.Data); if (id != null) { await InspectMatchReview(viewer, id); await Load(); } });
        inspect.Click += async (_, _) => await Work(async () => { if (reviews.SelectedItem is not MatchItem selected) throw new InvalidOperationException("请选择一条复核提案。"); await InspectMatchReview(viewer, selected.Data.Text("id")); await Load(); });
        tabs.SelectionChanged += (_, e) => { if (e.Source == tabs) UpdatePage(); };
        viewer.Closing += (_, e) => { if (saving) e.Cancel = true; }; await Load(); viewer.ShowDialog();
    }
    private Task<string?> CreateMatchReview(Window owner, string kind, JsonNode source)
    {
        var identify = new RequestEditor(owner, "核对来源并选择目标", $"{source.Text("title")}\n成果 {source.Text("workId")} · 修订 {source.Number("baseRevision")} · 贡献位置 {source.Number("position")}\n来源人物：{source.Text("name")} · ORCID {source.Text("orcid", "未知")}\n来源原文和已有映射：\n{MatchJson(source["rawAffiliations"])}\n{MatchJson(source["affiliationMatches"])}", true, "建立待复核提案");
        var alias = new ComboBox { ItemsSource = kind == "PERSON" ? new[] { source.Text("name") } : source["unmatchedAffiliations"]!.AsArray().Select(s => s!.ToString()).ToArray(), SelectedIndex = -1 }; identify.AddField("本次核对的来源姓名 / 单条机构原文 *", alias);
        var query = identify.TextField("候选姓名、机构名或独立ID（可留空按所选原文搜索）", "", 2000, true);
        var load = new Button { Content = "查找候选（不会自动关联）" }; identify.AddField("候选检索", load);
        var candidates = new ListBox { Height = 160 }; identify.AddField("选择目标：核对独立ID、ORCID与机构背景 *", candidates);
        var candidateStatus = new TextBox { IsReadOnly = true, Text = "请先选择来源原文，再检索候选。", TextWrapping = TextWrapping.Wrap, Height = 60 }; identify.AddField("候选检索状态", candidateStatus);
        int page = 0; long total = 0; var previous = new Button { Content = "候选上一页" }; var next = new Button { Content = "候选下一页" }; identify.AddField("候选翻页", previous); identify.AddField("继续候选", next);
        async Task Search()
        {
            if (alias.SelectedItem is not string original) throw new InvalidOperationException("请选择本次核对的来源原文。");
            var result = await api.Get("api/admin/matches/candidates?kind=" + kind + "&alias=" + Uri.EscapeDataString(original) + "&q=" + Uri.EscapeDataString(query.Text.Trim()) + "&dataset=" + (source.Flag("simulated") ? "demo" : "real") + "&page=" + page + "&size=20");
            total = result.Number("total"); candidates.ItemsSource = result["items"]!.Items().Select(row => new MatchItem(row, MatchTargetSummary(kind, row) + "\n已确认别名：" + MatchJson(row["confirmedAliases"]))).ToList();
            candidateStatus.Text = $"{total} 个候选 · 第 {page + 1}/{Math.Max(1, (total + 19) / 20)} 页。名称相同或别名相同不证明身份。"; previous.IsEnabled = page > 0; next.IsEnabled = (long)(page + 1) * 20 < total && (long)(page + 1) * 20 < 10000;
        }
        bool loading = false;
        async Task SearchSafe(int delta, bool reset)
        {
            if (loading) return; loading = true; alias.IsEnabled = query.IsEnabled = load.IsEnabled = previous.IsEnabled = next.IsEnabled = false;
            int oldPage = page; try { page = reset ? 0 : page + delta; await Search(); } catch (Exception ex) { page = oldPage; candidateStatus.Text = ex.Message; } finally { loading = false; alias.IsEnabled = query.IsEnabled = load.IsEnabled = true; previous.IsEnabled = page > 0; next.IsEnabled = (long)(page + 1) * 20 < total && (long)(page + 1) * 20 < 10000; }
        }
        load.Click += async (_, _) => await SearchSafe(0, true); previous.Click += async (_, _) => await SearchSafe(-1, false); next.Click += async (_, _) => await SearchSafe(1, false);
        alias.SelectionChanged += (_, _) => { candidates.ItemsSource = null; page = 0; total = 0; previous.IsEnabled = next.IsEnabled = false; candidateStatus.Text = "来源选择已变化，请重新检索并选择目标。"; };
        query.TextChanged += (_, _) => { candidates.ItemsSource = null; page = 0; total = 0; previous.IsEnabled = next.IsEnabled = false; };
        var reason = identify.TextField("候选判定依据 *", "", 2000, true, true); var evidence = identify.TextField("核验来源页面 *", "", 2048, true); string? id = null;
        identify.SaveAction = async () =>
        {
            if (loading || alias.SelectedItem is not string original || candidates.SelectedItem is not MatchItem selected) throw new InvalidOperationException("请检索并明确选择独立目标。");
            var created = await api.Post("api/admin/matches", new { kind, workId = source.Text("workId"), position = source.Number("position"), targetId = selected.Data.Text("id"), baseRevision = source.Number("baseRevision"), aliasText = original, reason = reason.Text, evidenceUrl = evidence.Text.Trim() }); id = created.Text("id");
        };
        identify.Closing += (_, e) => { if (loading) e.Cancel = true; };
        return Task.FromResult(identify.ShowDialog() == true ? id : null);
    }
    private async Task InspectMatchReview(Window owner, string id)
    {
        bool again;
        do
        {
            again = false; var data = await api.Get("api/admin/matches/" + id); bool open = data.Text("state") == "OPEN";
            var review = new RequestEditor(owner, "比较署名匹配资料与裁决", $"{MatchKind(data.Text("kind"))} · {data.Text("state")} · 提案 {id} · 版本 {data.Number("version")}\n来源成果 {data.Text("workId")} · 贡献位置 {data.Number("contributorPosition")}\n基准修订 {data.Number("baseRevision")} / 当前修订 {data.Number("currentRevision")}\n目标独立ID {data.Text("targetId")}\n别名 {data.Text("aliasText")}\n原始依据 {data.Text("reason")}\n{data.Text("evidenceUrl")}", open, "保存裁决 / 刷新提案");
            review.TextField("所选来源署名与未匹配残留", MatchSourceSummary(data["basis"]!["source"]!), 20000, false, true);
            review.TextField("所选目标的当前公开身份资料", MatchTargetSummary(data.Text("kind"), data["currentTarget"]!), 20000, false, true);
            review.TextField("建立提案时的来源署名与目标资料", MatchJson(data["basis"]), 200000, false, true);
            review.TextField("当前公开资料（重排、修订或目标变化后须重新逐项核对）", MatchJson(data["currentWork"]) + "\n目标：\n" + MatchJson(data["currentTarget"]), 200000, false, true);
            review.TextField("完整材料与裁决历史", MatchJson(data["events"]), 1000000, false, true);
            if (open)
            {
                var action = new ComboBox { ItemsSource = new[] { new ReferenceItem("ADOPT", "采纳：发布此条映射并确认别名"), new ReferenceItem("KEEP", "保留未匹配：维持当前公开资料"), new ReferenceItem("REJECT", "驳回此候选"), new ReferenceItem("REFRESH", "已核对最新资料：刷新提案，暂不发布") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = -1 }; review.AddField("明确处理动作 *", action);
                var checkedContext = new CheckBox { Content = "已逐项核对原始署名、独立目标ID和当前资料；同名不作身份依据" }; review.AddField("采纳 / 刷新的资料复核", checkedContext);
                var reason = review.TextField("本次核验或不采纳的理由 *", "", 2000, true, true);
                review.SaveAction = async () =>
                {
                    string choice = SelectedId(action); if (choice == "") throw new InvalidOperationException("请明确选择处理动作。");
                    if ((choice is "ADOPT" or "REFRESH") && checkedContext.IsChecked != true) throw new InvalidOperationException("请先逐项核对来源与目标的当前资料。");
                    if (choice == "REFRESH") { await api.Post("api/admin/matches/" + id + "/refresh", new { version = data.Number("version"), baseRevision = data.Number("currentRevision"), reason = reason.Text }); again = true; }
                    else await api.Post("api/admin/matches/" + id, new { version = data.Number("version"), action = choice, reason = reason.Text });
                };
            }
            if (review.ShowDialog() != true) again = false;
        } while (again);
    }
}
