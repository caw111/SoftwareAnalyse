using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void WorkMergeClick(object sender, RoutedEventArgs e) => await Run(ShowWorkMerge);
    private async Task ShowWorkMerge()
    {
        RequireAccount("ADMIN");
        var identify = new RequestEditor(this, "选择重复成果", "明确指定重复源ID与规范目标ID。规范目标保留题录主值；贡献、机构、领域和来源另行迁移，原始记录与私人说明可追溯。", true, "比较两条成果");
        var source = identify.TextField("重复源成果ID *", (AdminWorks.SelectedItem as WorkVm)?.Id ?? "", 36, true); var target = identify.TextField("规范目标成果ID *", "", 36, true); JsonNode? preview = null;
        identify.SaveAction = async () => preview = await api.Get("api/admin/work-merges/preview?source=" + Uri.EscapeDataString(source.Text.Trim()) + "&target=" + Uri.EscapeDataString(target.Text.Trim()));
        if (identify.ShowDialog() != true || preview == null) return;
        var review = new RequestEditor(this, "比较并归并重复成果", preview.Text("notes"), true, "确认归并并发布");
        string Describe(JsonNode work) => WorkSummary(work) + "DOI：" + work.Text("doi", "无") + "\n领域：" + string.Join("、", work["fields"]!.AsArray().Select(i => i?.ToString())) + "\n载体：" + work.Text("venue") + "\n摘要：" + work.Text("abstractText") + "\n引用：" + work.Text("citationCount", "未知") + " · " + work.Text("citationSource") + "\n开放状态：" + work.Text("oaStatus");
        review.TextField($"重复源 {preview.Text("sourceId")} · 修订 {preview.Number("sourceRevision")} · 确认关系 {preview.Number("sourceBindings")}", Describe(preview["source"]!), 60000, false, true);
        review.TextField($"规范目标 {preview.Text("targetId")} · 修订 {preview.Number("targetRevision")} · 确认关系 {preview.Number("targetBindings")}", Describe(preview["target"]!), 60000, false, true);
        var acknowledge = new CheckBox { Content = "已逐项核对两条资料，确认重复且目标主值正确；已了解两边私人说明将先归档" }; review.AddField("归并范围核验", acknowledge);
        var reason = review.TextField("重复判定与归并原因 *", "", 2000, true, true); var evidence = review.TextField("可核查的归并证据页面 *", "", 2048, true); string? signature = null, requestKey = null;
        review.SaveAction = async () =>
        {
            if (acknowledge.IsChecked != true) throw new InvalidOperationException("请先逐项核对并确认归并范围。");
            string current = reason.Text + "|" + evidence.Text; if (signature != current) { signature = current; requestKey = Guid.NewGuid().ToString("N"); }
            await api.Post("api/admin/work-merges", new { requestKey, sourceId = preview.Text("sourceId"), targetId = preview.Text("targetId"), sourceRevision = preview.Number("sourceRevision"), targetRevision = preview.Number("targetRevision"), reason = reason.Text, evidenceUrl = evidence.Text.Trim() });
        };
        if (review.ShowDialog() == true) { adminRevision = null; await LoadAdminCatalog(); ShowMessage("归并已发布，旧ID可导航到规范成果，私人说明快照由本人查看。"); }
    }
}
