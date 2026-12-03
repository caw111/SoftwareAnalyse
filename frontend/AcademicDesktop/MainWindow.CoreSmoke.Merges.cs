using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyWorkMerge(ApiClient owner, ApiClient reviewer, JsonNode admin, string scholarId, string suffix, string output, JsonObject screenshots)
    {
        await CreateAndSubmit("PORTAL", scholarId, "原生合成账号重新申请已有门户，独立审核，不自动恢复旧成果确认。", "");
        var portal = (await owner.Get("api/claims")).Items().Single(c => c.Text("kind") == "PORTAL" && c.Text("state") == "PENDING_REVIEW"); await ApproveSmokeClaim(reviewer, portal.Text("id"), account!.Text("id")); account = await owner.Get("api/auth/me");
        string sourceTitle = "重复源项目" + suffix[..10], targetTitle = "规范项目" + suffix[..10], sourceKey = "merge-source-" + suffix, targetKey = "merge-target-" + suffix;
        object Fixture(string key, string title) => new { type = "PROJECT", title, date = "2026", identifier = key, identifierType = "source_record", authority = "模拟资助单位", abstractText = "同一合成项目的两个来源，显式核对后归并。", venue = "模拟项目公告", sourceKey = key, sourceUrl = "https://example.org/native-merge/" + key, oaStatus = "UNKNOWN", simulated = true, contributors = new[] { new { scholarId, name = "归并模拟人员", role = "PI", institutionId = "I1" } }, institutionIds = new[] { "I1" }, fields = new[] { "归并模拟领域" }, details = new { } };
        await reviewer.Post("api/admin/imports", new { requestKey = "native-merge-create-" + suffix, sourceName = "NativeMergeFixture", works = new[] { Fixture(sourceKey, sourceTitle), Fixture(targetKey, targetTitle) } });
        var works = (await owner.Get("api/works?dataset=demo&type=PROJECT&scholar=" + scholarId + "&size=100"))["items"]!.Items().ToList(); string src = works.Single(w => w.Text("title") == sourceTitle).Text("id"), dst = works.Single(w => w.Text("title") == targetTitle).Text("id");
        foreach (string id in new[] { src, dst }) { await CreateAndSubmit("OUTCOME", id, "同一合成账号分别核验两条记录，归并时必须保留两份原说明。", "PI"); var claim = (await owner.Get("api/claims")).Items().Single(c => c.Text("kind") == "OUTCOME" && c.Text("targetId") == id && c.Text("state") == "PENDING_REVIEW"); await ApproveSmokeClaim(reviewer, claim.Text("id"), account.Text("id")); }
        foreach (var work in (await owner.Get("api/me/outcomes")).Items()) if (work.Text("id") == src || work.Text("id") == dst) await owner.Post("api/me/outcomes/" + work.Text("id") + "/annotation", new { bindingId = work.Number("bindingId"), version = work.Number("annotationVersion"), tags = "原生归并快照", note = work.Text("id") == src ? "重复源的私人说明必须保留" : "规范目标的私人说明必须保留", displayOrder = work.Text("id") == src ? 7 : 3 });
        long old = (await owner.Get("api/works/" + src)).Number("revision");
        api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(7); AdminCatalogTabs.SelectedIndex = 1; await LoadAdminCatalog(); UpdateLayout();
        await CorePerformWorkMerge(src, dst, output, screenshots);
        var redirected = await owner.Get("api/works/" + src); AssertSmoke(redirected.Text("id") == dst && redirected.Text("requestedId") == src, "旧ID未导航到规范成果。"); AssertSmoke((await owner.Get($"api/works/{src}?revision={old}")).Text("id") == src, "归并破坏旧目录。");
        await reviewer.Post("api/admin/imports", new { requestKey = "native-merge-recollect-" + suffix, sourceName = "NativeMergeFixture", works = new[] { Fixture(sourceKey, sourceTitle) } });
        var alias = await owner.Get("api/works?dataset=demo&q=" + Uri.EscapeDataString(sourceKey)); AssertSmoke(alias.Number("total") == 1 && alias["items"]!.Items().Single().Text("id") == dst, "来源复采或旧标识检索产生重复成果。");
        var archive = await owner.Get("api/me/outcome-merge-archives"); AssertSmoke(archive.Items().Count() == 2 && archive.Items().Any(w => w.Text("personalNote") == "重复源的私人说明必须保留") && archive.Items().Any(w => w.Text("personalNote") == "规范目标的私人说明必须保留"), "同人双确认丢失私人快照。");
        api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(5); await LoadMine(); AssertSmoke(MyWorks.Items.OfType<WorkVm>().Single().Id == dst, "归并后本人确认未按规范成果去重。"); await ShowDetail(src, null); AssertSmoke(DetailPanel.Children.OfType<TextBlock>().Any(t => t.Text.Contains("已归并")), "成果详情缺少旧ID去向提示。");
        await CoreViewMergeArchive(output, screenshots);
    }
    private async Task CorePerformWorkMerge(string source, string target, string output, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; DateTime deadline = DateTime.UtcNow.AddSeconds(40); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var form = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(w => w.IsVisible); if (form == null) return;
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("归并表单超时。");
                if (stage == 0 && form.Title == "选择重复成果") { CoreControls<TextBox>(form).Single(b => AutomationProperties.GetName(b) == "重复源成果ID *").Text = source; CoreControls<TextBox>(form).Single(b => AutomationProperties.GetName(b) == "规范目标成果ID *").Text = target; stage = 1; }
                else if (stage == 1 && form.Title == "比较并归并重复成果")
                {
                    AssertSmoke(CoreControls<TextBox>(form).Count(b => b.IsReadOnly) == 2, "归并未显示两方完整资料。"); CoreControls<CheckBox>(form).Single().IsChecked = true; CoreControls<TextBox>(form).Single(b => AutomationProperties.GetName(b) == "重复判定与归并原因 *").Text = "两条合成项目记录为明确重复，保留目标主值并保存两边私人说明。"; CoreControls<TextBox>(form).Single(b => AutomationProperties.GetName(b) == "可核查的归并证据页面 *").Text = "https://example.org/native-merge-evidence";
                    var scroll = CoreControls<ScrollViewer>(form).First(); scroll.ScrollToTop(); form.UpdateLayout(); CoreCapture(form, Path.Combine(Path.GetDirectoryName(output)!, "core-merge-compare-top.png")); screenshots["mergeCompareTop"] = "core-merge-compare-top.png"; scroll.ScrollToEnd(); form.UpdateLayout(); CoreCapture(form, Path.Combine(Path.GetDirectoryName(output)!, "core-merge-compare-bottom.png")); screenshots["mergeCompareBottom"] = "core-merge-compare-bottom.png"; stage = 2;
                }
                else { if (stage == 2 && CoreControls<TextBlock>(form).Any(t => AutomationProperties.GetAutomationId(t) == "RequestError" && t.Text.Length > 0)) throw new InvalidOperationException(CoreControls<TextBlock>(form).Single(t => AutomationProperties.GetAutomationId(t) == "RequestError").Text); return; }
                CoreControls<Button>(form).Single(b => AutomationProperties.GetAutomationId(b) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            } catch (Exception ex) { failure = ex; form.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "归并重复成果"))); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(stage == 2, "原生归并流程未完成。");
    }
    private async Task CoreViewMergeArchive(string output, JsonObject screenshots)
    {
        Exception? failure = null; bool seen = false; var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "本人失效成果与说明" && w.IsVisible); if (viewer == null) return;
            try { var text = string.Join("\n", CoreControls<TextBlock>(viewer).Select(t => t.Text)); AssertSmoke(text.Contains("重复源的私人说明必须保留") && text.Contains("规范目标的私人说明必须保留"), "本人归并归档缺少任一原始说明。"); CoreControls<ScrollViewer>(viewer).First().ScrollToEnd(); viewer.UpdateLayout(); CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-merge-private-archives.png")); screenshots["mergePrivateArchives"] = "core-merge-private-archives.png"; seen = true; viewer.Close(); timer.Stop(); } catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };
        UpdateLayout(); timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "失效成果与说明"))); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(seen, "归并私人说明未完成原生验收。");
    }
}
