using System.Windows;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void CatalogRetentionClick(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        RequireAccount("ADMIN");
        const string endpoint = "api/admin/catalog-retention";
        var client = api;
        var policy = await client.Get(endpoint);
        var editor = new RequestEditor(this, "目录版本保留与回收",
            $"旧版本保留 {policy.Number("retentionHours")} 小时。当前版本 {policy.Number("currentRevision")} 始终可查。\n" +
            $"已回收至版本 {policy.Number("minimumAvailableRevision")} 之前，本次可回收至版本 {policy.Number("eligibleBeforeRevision")} 之前。\n" +
            $"最近回收时间：{CrawlDisplay.Time(policy, "lastReclaimedAt")}。\n\n" +
            "回收会删除过期区间的检索索引。规范记录、来源原文与治理历史继续保存。",
            true, "执行过期索引回收") { Height = 480 };
        var reason = editor.TextField("回收理由", "", 2000, true, true);
        editor.SaveAction = async () =>
        {
            string explanation = reason.Text.Trim();
            if (explanation.Length == 0) throw new InvalidOperationException("请填写本次回收的理由。");
            var result = await client.Post(endpoint + "/reclaim", new { reason = explanation });
            var counts = result["deleted"]!;
            ShowMessage($"回收已记录。当前版本 {result.Number("currentRevision")}，保留下限 {result.Number("minimumAvailableRevision")}。" +
                $"删除检索词 {counts.Number("search_term")} 条、检索文档 {counts.Number("search_document")} 条、" +
                $"筛选值 {counts.Number("work_search_value")} 条、检索投影 {counts.Number("work_search_projection")} 条。");
        };
        editor.ShowDialog();
    });
}
