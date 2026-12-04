using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private static T CoreStatisticsControl<T>(DependencyObject root, string id) where T : FrameworkElement => CoreControls<T>(root).Single(control => AutomationProperties.GetAutomationId(control) == id);
    private static Window? CoreStatisticsWindow(string title) => Application.Current.Windows.OfType<Window>().FirstOrDefault(window => window.Title == title && window.IsVisible);
    private static void CoreStatisticsQueue(Window window, string id) => window.Dispatcher.BeginInvoke(new Action(() => CoreStatisticsControl<Button>(window, id).RaiseEvent(new RoutedEventArgs(Button.ClickEvent))));
    private static void CoreStatisticsCapture(Window viewer, string name, string output, JsonObject screenshots)
    {
        CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, name + ".png")); screenshots[name] = name + ".png";
    }
    private async Task CoreDriveStatisticsTasks(Func<Window, int, int> step)
    {
        int stage = 0;
        var trace = new List<string>();
        // Observe each nested ShowDialog from an independent task. WPF can suspend a
        // dispatcher timer while a dialog's message loop unwinds into its owner.
        async Task Drive()
        {
            var deadline = DateTime.UtcNow.AddSeconds(40);
            try
            {
                while (stage < 100)
                {
                    await Task.Delay(100).ConfigureAwait(false);
                    await Dispatcher.InvokeAsync(() =>
                    {
                        if (DateTime.UtcNow > deadline)
                        {
                            var windows = Application.Current.Windows.OfType<Window>().Where(window => window.IsVisible)
                                .Select(window => $"{window.Title} [active={window.IsActive}, loaded={window.IsLoaded}, enabled={(window.Content as UIElement)?.IsEnabled}]");
                            var active = Application.Current.Windows.OfType<Window>().FirstOrDefault(window => window.IsActive);
                            var buttons = active == null ? "" : string.Join("、", CoreControls<Button>(active).Where(b => b.IsVisible)
                                .Select(b => $"{b.Content}={b.IsEnabled}"));
                            throw new TimeoutException($"统计任务阶段 {stage} 超时。进度 {string.Join(" / ", trace)}。窗口 {string.Join("、", windows)}。操作 {buttons}");
                        }
                        if (CoreStatisticsWindow("统计更新任务") is not Window viewer) return;
                        int next = step(viewer, stage);
                        if (next == stage) return;
                        trace.Add($"{stage}→{next}");
                        stage = next;
                        deadline = DateTime.UtcNow.AddSeconds(40);
                    }, DispatcherPriority.Normal).Task.ConfigureAwait(false);
                }
            }
            catch
            {
                for (int i = 0; i < 8; i++)
                {
                    bool closedAll = await Dispatcher.InvokeAsync(() =>
                    {
                        var child = Application.Current.Windows.OfType<Window>().LastOrDefault(window => window != this && window.IsVisible);
                        child?.Close();
                        return child == null;
                    }).Task.ConfigureAwait(false);
                    if (closedAll) break;
                    await Task.Delay(50).ConfigureAwait(false);
                }
                throw;
            }
        }
        var driver = Drive();
        var opened = CoreClick(CoreStatisticsControl<Button>(this, "StatisticsTasksOpen"));
        await driver;
        await opened;
        AssertSmoke(Banner.Visibility != Visibility.Visible, "统计更新任务没有完成原生窗口流程：" + BannerText.Text);
    }
    private async Task CoreVerifyStatisticsTasks(ApiClient reviewer, string suffix, string output, JsonObject screenshots)
    {
        AssertSmoke(ServerEndpoint.IsLocalDemo(ServerAddress.Text), "统计任务原生验收只允许本机模拟资料。");
        var originalClient = api; var originalAccount = account?.DeepClone(); int originalPage = Pages.SelectedIndex;
        string scope = "native-statistics-" + suffix, firstTaskId = ""; long fixedRevision = 0;
        object Paper(int index) => new { type = "PAPER", title = scope + " paper " + index, date = "2025", doi = "10.5555/native-statistics-" + suffix + "-" + index,
            abstractText = "合成统计重建验收资料。", venue = "Native statistics", citationCount = index + 2, citationSource = "NativeFixture", oaStatus = index == 0 ? "OPEN" : "UNKNOWN", simulated = true,
            sourceKey = scope + "-" + index, sourceUrl = "https://example.org/native-statistics/" + suffix + "/" + index,
            contributors = new[] { new { scholarId = "S1", name = "张伟", role = "AUTHOR", institutionId = "I1" } }, institutionIds = new[] { "I1" }, fields = Array.Empty<string>(), details = new { } };
        await reviewer.Post("api/admin/imports", new { requestKey = "native-statistics-base-" + suffix, sourceName = "NativeStatistics", works = new[] { Paper(0), Paper(1) } });
        try
        {
            api = reviewer; account = await reviewer.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(9); await LoadAdminStats();
            int round = 0; DateTime nextPoll = DateTime.MinValue;
            await CoreDriveStatisticsTasks((viewer, stage) =>
            {
                var editor = CoreStatisticsWindow("新建统计更新任务") as RequestEditor;
                var snapshot = CoreStatisticsWindow("统计快照结果"); var works = CoreStatisticsWindow("统计快照成果明细"); var paper = CoreStatisticsWindow("公开成果详情");
                if (editor != null)
                {
                    var error = CoreStatisticsControl<TextBlock>(editor, "RequestError"); if (error.Text.Length > 0) throw new InvalidOperationException(error.Text);
                    if (stage != 1) return stage;
                    CoreControls<ComboBox>(editor).Single(control => AutomationProperties.GetName(control) == "统计数据范围").SelectedValue = "demo";
                    CoreControls<ComboBox>(editor).Single(control => AutomationProperties.GetName(control) == "成果类型").SelectedValue = "PAPER";
                    var boxes = CoreControls<TextBox>(editor).Where(control => AutomationProperties.GetName(control).Length > 0).ToDictionary(AutomationProperties.GetName);
                    boxes["成果关键词"].Text = scope; boxes["署名机构独立ID（可空）"].Text = "I1"; boxes["学者独立ID（可空）"].Text = "S1"; boxes["起始成果年（可空）"].Text = "2024"; boxes["截止成果年（可空）"].Text = "2026";
                    CoreControls<CheckBox>(editor).Single().IsChecked = true;
                    if (round == 0) { ((ScrollViewer)editor.Content).ScrollToTop(); CoreStatisticsCapture(editor, "core-statistics-create-top", output, screenshots); ((ScrollViewer)editor.Content).ScrollToEnd(); CoreStatisticsCapture(editor, "core-statistics-create-bottom", output, screenshots); }
                    CoreStatisticsQueue(editor, "SaveRequest"); return 2;
                }
                var root = CoreStatisticsControl<Grid>(viewer, "StatisticsTasksRoot");
                if (stage == 0) { CoreStatisticsQueue(viewer, "StatisticsTaskCreate"); return 1; }
                if (stage == 2 && root.IsEnabled)
                {
                    string message = CoreStatisticsControl<TextBlock>(viewer, "StatisticsTasksMessage").Text; AssertSmoke(message.Length == 0, "统计任务创建或刷新失败：" + message);
                    var task = CoreStatisticsControl<TextBox>(viewer, "StatisticsTaskDetail").DataContext as JsonNode ?? throw new InvalidOperationException("统计任务缺少服务端详情。");
                    AssertSmoke(task.Text("dataset") == "demo" && task["filters"]!.Text("q") == scope && task["filters"]!.Number("from") == 2024 && task["filters"]!.Number("to") == 2026, "实际任务范围与原生表单不一致。");
                    AssertSmoke(task.Text("state") != "FAILED", "统计任务后台失败：" + task.Text("errorMessage"));
                    if (task.Text("state") != "SUCCESS") { if (DateTime.UtcNow >= nextPoll) { nextPoll = DateTime.UtcNow.AddMilliseconds(400); CoreStatisticsQueue(viewer, "StatisticsTaskRefresh"); } return stage; }
                    AssertSmoke(task["result"]!["metrics"]!.Number("total") == 2 && task["result"]!.Number("generatedAt") > 0 && !CoreStatisticsControl<Button>(viewer, "StatisticsTaskRetry").IsEnabled, "成功任务没有发布固定生成时间和精确计数，或错误允许重试。");
                    if (round == 0) { firstTaskId = task.Text("id"); fixedRevision = task.Number("targetRevision"); }
                    else AssertSmoke(task.Text("id") != firstTaskId && task.Number("targetRevision") == fixedRevision && task["previousSuccess"]!.Text("id") == firstTaskId && CoreStatisticsControl<Button>(viewer, "StatisticsTaskPreviousResult").IsEnabled, "重复提交覆盖了旧任务或丢失上次成功统计。");
                    CoreStatisticsCapture(viewer, round == 0 ? "core-statistics-success" : "core-statistics-repeat-no-double-count", output, screenshots); CoreStatisticsQueue(viewer, "StatisticsTaskResult"); return 3;
                }
                if (stage == 3 && snapshot != null)
                {
                    var summary = CoreStatisticsControl<TextBlock>(snapshot, "StatisticsSnapshotSummary"); AssertSmoke(summary.Text.Contains("规范成果 2 项") && summary.Text.Contains("论文 2 篇"), "原生结果页未显示实际快照计数。");
                    CoreStatisticsCapture(snapshot, "core-statistics-snapshot-" + round, output, screenshots);
                    if (round == 1) { CoreStatisticsQueue(snapshot, "StatisticsSnapshotBack"); return 8; }
                    CoreStatisticsQueue(snapshot, "StatisticsSnapshotWorks"); return 4;
                }
                if (stage == 4 && works != null)
                {
                    var rows = CoreStatisticsControl<DataGrid>(works, "StatisticsSnapshotWorkRows"); AssertSmoke(rows.Items.Count == 2 && rows.Items.OfType<WorkVm>().All(item => item.Title.StartsWith(scope, StringComparison.Ordinal)), "统计明细没有使用相同筛选条件。");
                    CoreStatisticsCapture(works, "core-statistics-versioned-works", output, screenshots); CoreStatisticsQueue(works, "StatisticsWorksOpen"); return 5;
                }
                if (stage == 5 && paper != null)
                {
                    AssertSmoke(CoreControls<TextBlock>(paper).Any(text => text.Text.StartsWith(scope, StringComparison.Ordinal)), "统计明细没有打开相同范围成果。");
                    var back = CoreControls<Button>(paper).Single(button => Equals(button.Content, "返回"));
                    paper.Dispatcher.BeginInvoke(new Action(() => back.RaiseEvent(new RoutedEventArgs(Button.ClickEvent))));
                    return 6;
                }
                if (stage == 6 && paper == null && works != null && CoreStatisticsControl<Button>(works, "StatisticsWorksBack").IsEnabled)
                {
                    var rows = CoreStatisticsControl<DataGrid>(works, "StatisticsSnapshotWorkRows");
                    AssertSmoke(rows.Items.Count == 2 && rows.SelectedItem is WorkVm, "论文返回丢失统计明细或原选中项。");
                    CoreStatisticsQueue(works, "StatisticsWorksBack"); return 7;
                }
                if (stage == 7 && works == null && snapshot != null) { CoreStatisticsQueue(snapshot, "StatisticsSnapshotBack"); return 8; }
                if (stage == 8 && snapshot == null && root.IsEnabled)
                {
                    if (++round == 1) { CoreStatisticsQueue(viewer, "StatisticsTaskCreate"); return 1; }
                    CoreStatisticsQueue(viewer, "StatisticsTasksBack"); return 100;
                }
                return stage;
            });
            await reviewer.Post("api/admin/imports", new { requestKey = "native-statistics-new-revision-" + suffix, sourceName = "NativeStatistics", works = new[] { Paper(2) } });
            AssertSmoke((await reviewer.Get("api/works?dataset=demo&q=" + scope))["total"]?.GetValue<long>() == 3, "未成功制造新目录与历史统计差异。");
            await CoreDriveStatisticsTasks((viewer, stage) =>
            {
                var root = CoreStatisticsControl<Grid>(viewer, "StatisticsTasksRoot"); var snapshot = CoreStatisticsWindow("统计快照结果"); var works = CoreStatisticsWindow("统计快照成果明细");
                if (stage == 0 && root.IsEnabled)
                {
                    var rows = CoreStatisticsControl<DataGrid>(viewer, "StatisticsTasks"); rows.SelectedItem = rows.Items.OfType<StatisticsTaskVm>().Single(item => item.Id == firstTaskId); return 1;
                }
                if (stage == 1 && root.IsEnabled)
                {
                    var task = (JsonNode)CoreStatisticsControl<TextBox>(viewer, "StatisticsTaskDetail").DataContext; AssertSmoke(task.Text("id") == firstTaskId && task.Flag("stale") && task.Flag("releaseAvailable") && task.Number("targetRevision") == fixedRevision && task["result"]!["metrics"]!.Number("total") == 2, "目录更新覆盖了历史成功快照或没有标注过期范围。");
                    CoreStatisticsCapture(viewer, "core-statistics-old-snapshot-retained", output, screenshots); CoreStatisticsQueue(viewer, "StatisticsTaskResult"); return 2;
                }
                if (stage == 2 && snapshot != null) { AssertSmoke(CoreControls<TextBlock>(snapshot).Any(text => text.Text.Contains("旧版本快照")), "旧版结果没有明确标注。"); CoreStatisticsQueue(snapshot, "StatisticsSnapshotWorks"); return 3; }
                if (stage == 3 && works != null) { AssertSmoke(CoreStatisticsControl<DataGrid>(works, "StatisticsSnapshotWorkRows").Items.Count == 2 && CoreControls<TextBlock>(works).Any(text => text.Text.Contains("固定目录版本 " + fixedRevision)), "历史统计明细混入了新版本第3条记录。"); CoreStatisticsCapture(works, "core-statistics-old-version-drilldown", output, screenshots); CoreStatisticsQueue(works, "StatisticsWorksBack"); return 4; }
                if (stage == 4 && works == null && snapshot != null) { CoreStatisticsQueue(snapshot, "StatisticsSnapshotBack"); return 5; }
                if (stage == 5 && snapshot == null && root.IsEnabled) { CoreStatisticsQueue(viewer, "StatisticsTasksBack"); return 100; }
                return stage;
            });
        }
        finally { api = originalClient; account = originalAccount; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); if (CanAccessPage(originalPage)) SwitchPage(originalPage); busy = true; }
    }
}
