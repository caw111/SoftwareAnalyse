using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyAdminDashboard(ApiClient reviewer, JsonNode admin, string output, JsonObject screenshots)
    {
        AssertSmoke(DataScope == "demo", "管理中心原生验收只在本机模拟目录执行。");
        var originalClient = api; var originalAccount = account?.DeepClone();
        try
        {
            api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8); await LoadAdmin(); UpdateLayout();
            var kinds = new[] { "IDENTITY", "PORTAL", "PORTAL_NEW", "INSTITUTION", "OUTCOME", "REVOKE", "SUPPLEMENT", "INDEX", "CORRECTION" };
            AssertSmoke(AdminTodoKinds.Children.OfType<Button>().Select(b => b.Tag?.ToString()).ToHashSet().SetEquals(kinds), "管理中心未覆盖全部九类申请待办。");
            AssertSmoke(AdminTodoSummary.Text.Contains("公众反馈待处理") && AdminTodoSummary.Text.Contains("来源冲突") && AdminTodoSummary.Text.Contains("补采需关注") && AdminTodoSummary.Text.Contains("弱匹配待复核") && AdminTodoSummary.Text.Contains("过期审核占用"), "管理中心缺少新增治理入口的待办摘要。");
            await CoreClick(AdminTodoKinds.Children.OfType<Button>().Single(b => Equals(b.Tag, "INDEX")));
            AssertSmoke(SelectedId(AdminReviewKind) == "INDEX" && ReviewGrid.Items.OfType<ClaimVm>().All(c => c.Data.Text("kind") == "INDEX"), "点击补采待办未筛选到对应申请类型。");
            AdminReviewState.SelectedValue = "APPROVED"; await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "筛选审核队列")));
            AssertSmoke(ReviewGrid.Items.Count > 0 && ReviewGrid.Items.OfType<ClaimVm>().All(c => c.Data.Text("kind") == "INDEX" && c.Data.Text("state") == "APPROVED"), "申请类型和状态联合筛选未生效。");
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-admin-dashboard.png")); screenshots["adminDashboard"] = "core-admin-dashboard.png";
            await CoreAdminInspectEntry("公众反馈待办", "公众反馈审核", window => AssertSmoke(CoreControls<DataGrid>(window).Any(), "反馈入口没有打开受理列表。"));
            await CoreAdminInspectEntry("人物 / 机构匹配复核", "人物与机构署名复核", window => AssertSmoke(CoreControls<TabControl>(window).Any(), "弱匹配入口没有打开来源与提案列表。"));
            await CoreAdminInspectIndexAttention(output, screenshots);
            await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "来源冲突待办")));
            AssertSmoke(Pages.SelectedIndex == 7 && AdminCatalogTabs.SelectedIndex == 3, "来源冲突入口未打开数据质量页。");

            // Each real import creates a small simulated batch, so two log pages are verified without assuming earlier fixture counts.
            string suffix = Guid.NewGuid().ToString("N");
            for (int i = 0; i < 21; i++)
            {
                string key = $"dashboard-{suffix}-{i}";
                var work = new { type = "PROJECT", title = $"管理中心分页模拟项目 {i + 1}", date = "2026", identifier = key, identifierType = "source_record", authority = "模拟资助单位", abstractText = "仅用于本机原生验收", venue = "模拟项目", oaStatus = "UNKNOWN", simulated = true, sourceKey = key, sourceUrl = "https://example.org/native-dashboard/" + key, contributors = Array.Empty<object>(), institutionIds = Array.Empty<string>(), fields = Array.Empty<string>(), details = new { } };
                await reviewer.Post("api/admin/imports", new { requestKey = key, sourceName = "NativeAdminDashboard", works = new[] { work } });
            }
            AdminCatalogTabs.SelectedIndex = 2; await LoadAdminCatalog(); UpdateLayout();
            AssertSmoke(ImportsGrid.Items.Count == 20 && ImportsNext.IsEnabled && !ImportsPrevious.IsEnabled, "导入记录第一页未使用真实20条分页。");
            long? importBound = importsSnapshot; var firstImports = ImportsGrid.Items.OfType<ImportVm>().Select(i => i.Id).ToHashSet();
            await CoreClick(ImportsNext);
            AssertSmoke(importsPage == 1 && importsSnapshot == importBound && ImportsPrevious.IsEnabled && ImportsGrid.Items.Count > 0 && ImportsGrid.Items.OfType<ImportVm>().All(i => !firstImports.Contains(i.Id)), "导入记录第二页重复或丢失分页边界。");
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-admin-import-pagination.png")); screenshots["adminImportPagination"] = "core-admin-import-pagination.png";
            await CoreClick(ImportsPrevious); AssertSmoke(importsPage == 0 && ImportsGrid.Items.OfType<ImportVm>().Select(i => i.Id).ToHashSet().SetEquals(firstImports), "导入记录返回上一页没有恢复相同记录。");

            AdminCatalogTabs.SelectedIndex = 4; await LoadAdminCatalog(); UpdateLayout();
            AssertSmoke(AuditGrid.Items.Count == 20 && AuditNext.IsEnabled && !AuditPrevious.IsEnabled, "审计记录第一页未使用真实20条分页。");
            static string Value(object row, string name) => row.GetType().GetProperty(name)!.GetValue(row)!.ToString()!;
            var firstAudit = AuditGrid.Items.Cast<object>().Select(r => Value(r, "Id")).ToHashSet(); long? auditBound = auditSnapshot;
            AuditGrid.SelectedIndex = 0; AssertSmoke(AuditDetail.Text.Contains(Value(AuditGrid.SelectedItem, "Id")) && AuditDetail.Text.Contains("依据："), "审计选择没有显示原事件与处理依据。");
            await CoreClick(AuditNext);
            AssertSmoke(auditPage == 1 && auditSnapshot == auditBound && AuditPrevious.IsEnabled && AuditGrid.Items.Count > 0 && AuditGrid.Items.Cast<object>().All(r => !firstAudit.Contains(Value(r, "Id"))), "审计第二页重复或丢失事件序号边界。");
            var sequence = AuditGrid.Items.Cast<object>().Select(r => long.Parse(Value(r, "Sequence"))).ToList(); AssertSmoke(sequence.Zip(sequence.Skip(1), (a, b) => a > b).All(valid => valid), "审计记录未按唯一事件序号倒序显示。");
            AuditGrid.SelectedIndex = 0; UpdateLayout(); CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-admin-audit-pagination.png")); screenshots["adminAuditPagination"] = "core-admin-audit-pagination.png";
            await CoreClick(AuditPrevious); AssertSmoke(auditPage == 0 && AuditGrid.Items.Cast<object>().Select(r => Value(r, "Id")).ToHashSet().SetEquals(firstAudit), "审计返回上一页没有恢复相同事件。");
        }
        finally { api = originalClient; account = originalAccount; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); busy = true; }
    }
    private async Task CoreAdminInspectEntry(string entry, string title, Action<Window> inspect)
    {
        Exception? failure = null; bool seen = false; var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var window = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == title && w.IsVisible);
            if (window == null) return;
            try { window.UpdateLayout(); inspect(window); seen = true; } catch (Exception ex) { failure = ex; }
            finally { window.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, entry))); } finally { timer.Stop(); }
        if (failure != null) throw failure; AssertSmoke(seen, "管理中心入口没有打开目标窗口：" + entry);
    }
    private async Task CoreAdminInspectIndexAttention(string output, JsonObject screenshots)
    {
        int stage = 0; Exception? failure = null; var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var window = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "补采任务需关注" && w.IsVisible); if (window == null) return;
            try
            {
                var child = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "补采申请与进度" && w.IsVisible);
                if (failure != null) { if (child != null) child.Close(); if (((Grid)window.Content).IsEnabled) { window.Close(); timer.Stop(); } return; }
                if (stage == 0)
                {
                    window.UpdateLayout(); var grid = CoreControls<DataGrid>(window).Single(); AssertSmoke(grid.Items.Count > 0, "本机已停止的补采任务未进入需关注队列。");
                    grid.SelectedIndex = 0; CoreCapture(window, Path.Combine(Path.GetDirectoryName(output)!, "core-admin-index-attention.png")); screenshots["adminIndexAttention"] = "core-admin-index-attention.png";
                    stage = 1; CoreControls<Button>(window).Single(b => Equals(b.Content, "查看补采进度")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                if (stage == 1 && child != null) { child.UpdateLayout(); AssertSmoke(child.Owner == window && CoreControls<TabControl>(child).Any(), "补采需关注项没有打开原申请执行历史。"); stage = 2; child.Close(); return; }
                if (stage == 2 && ((Grid)window.Content).IsEnabled) { stage = 3; window.Close(); timer.Stop(); }
            }
            catch (Exception ex) { failure = ex; }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "补采需关注"))); } finally { timer.Stop(); }
        if (failure != null) throw failure; AssertSmoke(stage == 3, "补采需关注队列没有完成打开进度和返回。");
    }
}
