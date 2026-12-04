using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyMatchReviews(ApiClient reviewer, JsonNode admin, string suffix, string output, JsonObject screenshots)
    {
        AssertSmoke(ContributorAffiliation(new JsonObject { ["rawAffiliationsJson"] = "[\" Ａ 国大学 \" ]", ["affiliationMatches"] = new JsonArray(new JsonObject { ["sourceText"] = "a国大学", ["institutionId"] = "I1", ["institutionName"] = "规范机构" }) }).Contains("→ 规范机构（I1）"), "已确认原文映射的Unicode/空白变体被误显示为未匹配。");
        var originalClient = api; var originalAccount = account?.DeepClone(); int originalPage = Pages.SelectedIndex;
        string targetScholar = "MATCH-NATIVE-" + suffix, personAlias = "原生待识别人名" + suffix[..8];
        string rawFirst = "原生机构署名甲" + suffix[..8], rawSecond = "原生机构署名乙" + suffix[..8];
        await reviewer.Post("api/admin/scholars", new { id = targetScholar, name = "原生复核独立人物" + suffix[..8], institutionId = "I1", bio = "仅本机合成署名复核验收，不关联登录账号。", simulated = true });
        async Task<string> Publish(string key, string name, string[] affiliations)
        {
            string doi = "10.5555/native-match-" + suffix + "-" + key;
            var record = new { type = "PAPER", title = "原生署名复核" + key + suffix[..8], date = "2026", doi, abstractText = "合成署名与多机构原文，不包含真实身份主张。", venue = "模拟复核期刊", citationCount = (int?)null, citationSource = (string?)null, oaStatus = "UNKNOWN", simulated = true, sourceKey = doi, sourceUrl = "https://example.org/native-match/" + suffix + "/" + key,
                contributors = new[] { new { scholarId = (string?)null, name, role = "AUTHOR", institutionId = (string?)null, orcid = "", rawAffiliations = affiliations } }, institutionIds = Array.Empty<string>(), fields = Array.Empty<string>(), details = new { } };
            await reviewer.Post("api/admin/imports", new { requestKey = "native-match-" + suffix + "-" + key, sourceName = "NativeMatchReviews", works = new[] { record } });
            return (await reviewer.Get("api/works?dataset=demo&q=" + Uri.EscapeDataString(doi)))["items"]!.Items().Single().Text("id");
        }
        try
        {
            api = reviewer; account = await reviewer.Get("api/auth/me"); RequireAccount("ADMIN"); AssertSmoke(account.Text("id") == admin["user"]!.Text("id"), "署名验收未使用本次管理员会话。"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8); UpdateLayout();
            string work = await Publish("adopt", personAlias, new[] { rawFirst, rawSecond });
            var original = await reviewer.Get("api/works/" + work); long oldRevision = original.Number("revision");
            await CoreMatchAdoptFromSource("PERSON", work, personAlias, targetScholar, 0, output, "core-match-person", screenshots);
            var identified = await reviewer.Get("api/works/" + work); var identifiedPerson = identified["contributors"]!.Items().Single();
            AssertSmoke(identifiedPerson.Text("scholarId") == targetScholar && identifiedPerson.Text("name") == personAlias, "人物采纳未绑定独立ID或改写了来源姓名。");
            AssertSmoke((await reviewer.Get($"api/works/{work}?revision={oldRevision}"))["contributors"]!.Items().Single().Text("scholarId") == "", "署名复核覆盖旧目录。");
            AssertSmoke((await reviewer.Get("api/scholars?dataset=demo&q=" + Uri.EscapeDataString(targetScholar))).Items().Single().Flag("claimed") == false, "来源人物识别意外授予门户管理权。");
            AssertSmoke((await reviewer.Get("api/scholars/" + targetScholar + "/portal"))["statistics"]!["metrics"]!.Number("total") == 0, "来源署名识别被计为审核确认成果。");
            await CoreMatchAdoptFromSource("INSTITUTION", work, rawFirst, "I1", 1, output, "core-match-first-institution", screenshots);
            var first = (await reviewer.Get("api/works/" + work))["contributors"]!.Items().Single();
            AssertSmoke(first["affiliationMatches"]!.AsArray().Count == 1 && first.Text("institutionId") == "I1", "首个机构映射或兼容主机构未保存。");
            await CoreMatchAdoptFromSource("INSTITUTION", work, rawSecond, "I2", 2, output, "core-match-second-institution", screenshots);
            var after = await reviewer.Get("api/works/" + work); var person = after["contributors"]!.Items().Single();
            AssertSmoke(person.Text("institutionId") == "I1" && person["affiliationMatches"]!.Items().Select(m => m.Text("institutionId")).ToHashSet().SetEquals(new[] { "I1", "I2" }), "第二机构覆盖了主机构或吞掉前次映射。");
            AssertSmoke(JsonNode.Parse(person.Text("rawAffiliationsJson"))!.AsArray().Select(value => value!.ToString()).ToHashSet().SetEquals(new[] { rawFirst, rawSecond }), "机构采纳改写或丢弃了原始多机构署名。");
            AssertSmoke(after["institutions"]!.Items().Select(i => i.Text("id")).ToHashSet().SetEquals(new[] { "I1", "I2" }), "规范成果没有同时关联两个已复核机构。");
            string keepAlias = "原生保留未识别" + suffix[..8], rejectAlias = "原生驳回候选" + suffix[..8];
            foreach (var scenario in new[] { (Key: "keep", Alias: keepAlias, Action: "KEEP", State: "KEPT"), (Key: "reject", Alias: rejectAlias, Action: "REJECT", State: "REJECTED") })
            {
                string untouched = await Publish(scenario.Key, scenario.Alias, Array.Empty<string>()); var before = await reviewer.Get("api/works/" + untouched);
                var proposed = await reviewer.Post("api/admin/matches", new { kind = "PERSON", workId = untouched, position = 1, targetId = targetScholar, baseRevision = before.Number("contentRevision"), aliasText = scenario.Alias, reason = "合成候选，仅建立材料，不使用接口代替原生裁决。", evidenceUrl = "https://example.org/native-match/" + suffix + "/" + scenario.Key });
                await CoreMatchDecideExisting(proposed.Text("id"), scenario.Action, output, "core-match-" + scenario.Key, screenshots);
                var decided = await reviewer.Get("api/admin/matches/" + proposed.Text("id")); var current = await reviewer.Get("api/works/" + untouched);
                AssertSmoke(decided.Text("state") == scenario.State && current.Number("contentRevision") == before.Number("contentRevision") && current["contributors"]!.Items().Single().Text("scholarId") == "", "保留/驳回发布了未经采纳的来源映射。");
                AssertSmoke(decided["events"]!.Items().Any(e => e.Text("action") == scenario.Action && e.Text("reason").Contains("原生")), "原生裁决理由没有进入完整历史。");
            }
        }
        finally
        {
            api = originalClient; account = originalAccount; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); if (CanAccessPage(originalPage)) SwitchPage(originalPage); UpdateLayout(); busy = true;
        }
    }

    private async Task CoreMatchAdoptFromSource(string kind, string workId, string aliasText, string targetId, int expectedMappings, string output, string picture, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; bool finished = false; DateTime deadline = DateTime.UtcNow.AddSeconds(60);
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        void Capture(Window window, string name) { CoreCapture(window, Path.Combine(Path.GetDirectoryName(output)!, name + ".png")); screenshots[name] = name + ".png"; }
        void Save(RequestEditor editor) => CoreControls<Button>(editor).Single(b => AutomationProperties.GetAutomationId(b) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "人物与机构署名复核" && w.IsVisible);
            if (viewer == null) return;
            var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(w => w.Owner == viewer && w.IsVisible);
            if (failure != null) { editor?.Close(); viewer.Close(); return; }
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("原生来源署名采纳超时：" + kind + " / 阶段 " + stage);
                if (editor != null)
                {
                    editor.UpdateLayout(); var error = CoreControls<TextBlock>(editor).Single(t => AutomationProperties.GetAutomationId(t) == "RequestError"); if (error.Text.Length > 0) throw new InvalidOperationException(error.Text);
                    if (stage == 2 && editor.Title == "核对来源并选择目标")
                    {
                        CoreControls<ComboBox>(editor).Single(c => AutomationProperties.GetName(c) == "本次核对的来源姓名 / 单条机构原文 *").SelectedItem = aliasText;
                        CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "候选姓名、机构名或独立ID（可留空按所选原文搜索）").Text = targetId;
                        CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "候选判定依据 *").Text = "原生合成署名，按独立目标与来源逐项核查后建立提案。";
                        CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "核验来源页面 *").Text = "https://example.org/native-match-evidence";
                        stage = 3; CoreControls<Button>(editor).Single(b => Equals(b.Content, "查找候选（不会自动关联）")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                    }
                    if (stage == 3 && editor.Title == "核对来源并选择目标")
                    {
                        var load = CoreControls<Button>(editor).Single(b => Equals(b.Content, "查找候选（不会自动关联）")); if (!load.IsEnabled) return;
                        var candidates = CoreControls<ListBox>(editor).Single(c => AutomationProperties.GetName(c) == "选择目标：核对独立ID、ORCID与机构背景 *"); var candidate = candidates.Items.OfType<MatchItem>().SingleOrDefault(c => c.Data.Text("id") == targetId);
                        AssertSmoke(candidate != null, "明确ID没有返回可选目标：" + targetId); candidates.SelectedItem = candidate;
                        var scroll = (ScrollViewer)editor.Content; scroll.ScrollToTop(); editor.UpdateLayout(); Capture(editor, picture + "-proposal-top"); scroll.ScrollToEnd(); editor.UpdateLayout(); Capture(editor, picture + "-proposal-bottom"); stage = 4; Save(editor); return;
                    }
                    if (stage == 4 && editor.Title == "比较署名匹配资料与裁决")
                    {
                        string basis = CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "建立提案时的来源署名与目标资料").Text; var parsedBasis = JsonNode.Parse(basis)!;
                        bool hasAlias = kind == "PERSON" ? parsedBasis["source"]!.Text("name") == aliasText : parsedBasis["source"]!["rawAffiliations"]!.AsArray().Any(value => value?.ToString() == aliasText);
                        AssertSmoke(hasAlias && parsedBasis["target"]!.Text("id") == targetId, "比较资料缺少原始署名或独立目标ID。");
                        CoreControls<ComboBox>(editor).Single(c => AutomationProperties.GetName(c) == "明确处理动作 *").SelectedValue = "ADOPT"; CoreControls<CheckBox>(editor).Single(c => AutomationProperties.GetName(c) == "采纳 / 刷新的资料复核").IsChecked = true;
                        CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "本次核验或不采纳的理由 *").Text = "原生人工核验已完成，只采纳选中的单条来源映射，不推断其他身份授权。";
                        var scroll = (ScrollViewer)editor.Content; scroll.ScrollToTop(); editor.UpdateLayout(); Capture(editor, picture + "-review-top"); scroll.ScrollToEnd(); editor.UpdateLayout(); Capture(editor, picture + "-review-bottom"); stage = 5; Save(editor); return;
                    }
                    return;
                }
                var root = (DockPanel)viewer.Content; if (!root.IsEnabled) return; viewer.UpdateLayout();
                if (stage == 0)
                {
                    CoreControls<ComboBox>(viewer).Single(c => AutomationProperties.GetAutomationId(c) == "MatchKind").SelectedValue = kind; CoreControls<TextBox>(viewer).Single(b => AutomationProperties.GetName(b) == "按成果ID筛选来源").Text = workId;
                    stage = 1; CoreControls<Button>(viewer).Single(b => Equals(b.Content, "加载署名与复核队列")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                var sources = CoreControls<ListBox>(viewer).Single(c => AutomationProperties.GetAutomationId(c) == "MatchSources");
                if (stage == 1)
                {
                    var source = sources.Items.OfType<MatchItem>().SingleOrDefault(s => s.Data.Text("workId") == workId && s.Data.Number("position") == 1); AssertSmoke(source != null, "来源筛选未定位到指定贡献位置。"); sources.SelectedItem = source;
                    AssertSmoke(root.Children.OfType<TextBlock>().Single().Text.Contains("每页20条"), "署名队列未显示分页口径。"); Capture(viewer, picture + "-sources-before"); stage = 2;
                    var create = CoreControls<Button>(viewer).Single(b => Equals(b.Content, "选择独立目标并建立提案"));
                    // A synchronous modal must open after this timer tick returns so subsequent ticks can drive it.
                    viewer.Dispatcher.BeginInvoke(new Action(() => create.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)))); return;
                }
                if (stage == 5)
                {
                    if (kind == "PERSON") AssertSmoke(sources.Items.OfType<MatchItem>().All(s => s.Data.Text("workId") != workId), "已识别人物仍作为待识别姓名展示。");
                    else { var source = sources.Items.OfType<MatchItem>().Single(s => s.Data.Text("workId") == workId); AssertSmoke(source.Data["affiliationMatches"]!.AsArray().Count == expectedMappings && source.Data["unmatchedAffiliations"]!.AsArray().Count == 2 - expectedMappings, "多机构来源残留或已映射数量不正确。"); }
                    Capture(viewer, picture + "-sources-after"); finished = true; viewer.Close(); timer.Stop();
                }
            }
            catch (Exception ex) { failure = ex; editor?.Close(); viewer.Close(); }
        };
        timer.Start(); try { await ShowMatchReviews(); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(finished, "来源署名提案与原生采纳未完成。");
    }

    private async Task CoreMatchDecideExisting(string reviewId, string action, string output, string picture, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; bool finished = false; DateTime deadline = DateTime.UtcNow.AddSeconds(45); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "人物与机构署名复核" && w.IsVisible); if (viewer == null) return;
            var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(w => w.Owner == viewer && w.IsVisible);
            if (failure != null) { editor?.Close(); viewer.Close(); return; }
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("原生署名不采纳裁决超时：" + action);
                if (editor != null)
                {
                    editor.UpdateLayout(); var error = CoreControls<TextBlock>(editor).Single(t => AutomationProperties.GetAutomationId(t) == "RequestError"); if (error.Text.Length > 0) throw new InvalidOperationException(error.Text);
                    if (stage != 1 || editor.Title != "比较署名匹配资料与裁决") return;
                    AssertSmoke(CoreControls<TextBlock>(editor).Any(t => t.Text.Contains(reviewId)), "原生裁决打开了其他提案。"); CoreControls<ComboBox>(editor).Single(c => AutomationProperties.GetName(c) == "明确处理动作 *").SelectedValue = action;
                    CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "本次核验或不采纳的理由 *").Text = "原生复核选择" + (action == "KEEP" ? "保留未识别，来源证据不足。" : "驳回该独立候选，不能仅凭名称关联。");
                    var scroll = (ScrollViewer)editor.Content; scroll.ScrollToEnd(); editor.UpdateLayout(); CoreCapture(editor, Path.Combine(Path.GetDirectoryName(output)!, picture + ".png")); screenshots[picture] = picture + ".png"; stage = 2;
                    CoreControls<Button>(editor).Single(b => AutomationProperties.GetAutomationId(b) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                var root = (DockPanel)viewer.Content; if (!root.IsEnabled) return; var tabs = CoreControls<TabControl>(viewer).Single(); tabs.SelectedIndex = 1; viewer.UpdateLayout();
                var reviews = CoreControls<ListBox>(viewer).Single(c => AutomationProperties.GetAutomationId(c) == "MatchReviews");
                if (stage == 0)
                {
                    var item = reviews.Items.OfType<MatchItem>().SingleOrDefault(r => r.Data.Text("id") == reviewId); AssertSmoke(item != null, "待复核队列未出现本次合成提案。"); reviews.SelectedItem = item; stage = 1; CoreControls<Button>(viewer).Single(b => Equals(b.Content, "比较资料与裁决")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                if (stage == 2) { AssertSmoke(reviews.Items.OfType<MatchItem>().All(r => r.Data.Text("id") != reviewId), "已裁决提案仍留在待复核列表。"); finished = true; viewer.Close(); timer.Stop(); }
            }
            catch (Exception ex) { failure = ex; editor?.Close(); viewer.Close(); }
        };
        timer.Start(); try { await ShowMatchReviews(); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(finished, "原生保留或驳回流程未完成。");
    }
}
