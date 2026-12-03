using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Data;

namespace AcademicDesktop;

public partial class MainWindow
{
    private int importsPage, auditPage;
    private long? importsSnapshot, auditSnapshot;
    private async Task LoadAdminDashboard()
    {
        var data = await api.Get("api/admin/dashboard"); AdminTodoKinds.Children.Clear();
        foreach (var row in data["claims"]!.Items())
        {
            string kind = row.Text("kind"); string label = kind == "REVOKE" ? "撤销关联" : Labels.Kind(kind); var button = SecondaryButton($"{label} · 待审 {row.Number("pending")} / 处理中 {row.Number("reviewing")} / 待补充 {row.Number("needsInfo")}");
            button.Tag = kind; button.Click += async (_, _) => await Run(async () => { AdminReviewKind.SelectedValue = kind; AdminReviewState.SelectedIndex = 0; reviewPage = 0; await LoadAdmin(); }); AdminTodoKinds.Children.Add(button);
        }
        long matches(string kind) => data["matchKinds"]!.Items().Where(r => r.Text("kind") == kind).Sum(r => r.Number("count"));
        long feedbackMore = data["feedback"]!.Items().Where(r => r.Text("state") == "NEED_MORE_INFO").Sum(r => r.Number("count"));
        AdminTodoSummary.Text = $"公众反馈待处理 {data.Number("feedbackPending")} / 待补充 {feedbackMore} · 来源冲突 {data.Number("openConflicts")} · 补采需关注 {data.Number("indexAttention")}\n弱匹配待复核 {data.Number("matchOpen")}（人物 {matches("PERSON")} / 机构 {matches("INSTITUTION")}） · 过期审核占用：申请 {data.Number("expiredClaimLeases")} / 反馈 {data.Number("expiredFeedbackLeases")}（可重新领取）";
        AdminTodoNotes.Text = data.Text("notes");
    }
    private async void AdminReviewFilter(object sender, RoutedEventArgs e) => await Run(async () => { reviewPage = 0; await LoadAdmin(); });
    private async void DashboardFeedbackClick(object sender, RoutedEventArgs e) => await Run(ShowFeedbackHub);
    private async void DashboardConflictClick(object sender, RoutedEventArgs e) => await Run(async () => { SwitchPage(7); AdminCatalogTabs.SelectedIndex = 3; await LoadQuality(); UpdateLayout(); });
    private async void DashboardMatchClick(object sender, RoutedEventArgs e) => await Run(ShowMatchReviews);
    private async void DashboardIndexClick(object sender, RoutedEventArgs e) => await Run(ShowIndexAttention);
    private async Task LoadAdminImports()
    {
        RequireAccount("ADMIN"); var data = await api.Get($"api/admin/imports?page={importsPage}&size=20" + (importsSnapshot == null ? "" : "&snapshot=" + importsSnapshot));
        ImportsGrid.ItemsSource = data["items"]!.Items().Select(i => new ImportVm(i)).ToList(); importsSnapshot = data.Number("snapshot"); UpdatePager(data, ImportsPageInfo, ImportsPrevious, ImportsNext);
    }
    private async Task LoadAdminAudit()
    {
        RequireAccount("ADMIN"); var data = await api.Get($"api/admin/audit?page={auditPage}&size=20" + (auditSnapshot == null ? "" : "&snapshot=" + auditSnapshot));
        AuditGrid.ItemsSource = data["items"]!.Items().Select(a => new { Id = a.Text("id"), Sequence = a.Number("sequenceNo"), Actor = a.Text("actorName"), Action = a.Text("action"), ObjectId = a.Text("objectId"), Reason = a.Text("reason"), Created = DisplayTime(a, "createdAt"), Before = a.Text("beforeState"), After = a.Text("afterState") }).ToList();
        auditSnapshot = data.Number("snapshot"); UpdatePager(data, AuditPageInfo, AuditPrevious, AuditNext); AuditDetail.Clear();
    }
    private async void ImportsPageChanged(object sender, RoutedEventArgs e) => await Run(async () => { int before = importsPage; importsPage = Math.Max(0, importsPage + int.Parse(((Button)sender).Tag.ToString()!)); try { await LoadAdminImports(); } catch { importsPage = before; throw; } });
    private async void AuditPageChanged(object sender, RoutedEventArgs e) => await Run(async () => { int before = auditPage; auditPage = Math.Max(0, auditPage + int.Parse(((Button)sender).Tag.ToString()!)); try { await LoadAdminAudit(); } catch { auditPage = before; throw; } });
    private async void RefreshImports(object sender, RoutedEventArgs e) => await Run(async () => { int before = importsPage; long? bound = importsSnapshot; importsPage = 0; importsSnapshot = null; try { await LoadAdminImports(); } catch { importsPage = before; importsSnapshot = bound; throw; } });
    private async void RefreshAudit(object sender, RoutedEventArgs e) => await Run(async () => { int before = auditPage; long? bound = auditSnapshot; auditPage = 0; auditSnapshot = null; try { await LoadAdminAudit(); } catch { auditPage = before; auditSnapshot = bound; throw; } });
    private void AuditSelected(object sender, SelectionChangedEventArgs e)
    {
        var item = AuditGrid.SelectedItem; if (item == null) { AuditDetail.Clear(); return; }
        string Value(string name) => item.GetType().GetProperty(name)?.GetValue(item)?.ToString() ?? "";
        AuditDetail.Text = $"事件：{Value("Id")} · 序号 {Value("Sequence")}\n操作者：{Value("Actor")} · {Value("Created")}\n动作：{Value("Action")} · 对象 {Value("ObjectId")}\n状态：{Value("Before")} → {Value("After")}\n依据：{Value("Reason")}";
    }
    private async Task ShowIndexAttention()
    {
        RequireAccount("ADMIN");
        var viewer = new Window { Title = "补采任务需关注", Owner = this, Icon = Icon, Width = 920, Height = 600, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new Grid { Margin = new Thickness(20) }; root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); root.RowDefinitions.Add(new RowDefinition()); root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.Children.Add(Text("失败、停止、等待重试、预算限制及来源质量问题；打开申请详情后核对原因和执行历史。", 13));
        var rows = new DataGrid { AutoGenerateColumns = false, IsReadOnly = true, Margin = new Thickness(0, 12, 0, 10) }; Grid.SetRow(rows, 1); root.Children.Add(rows);
        foreach (var (title, key, width) in new[] { ("申请目标", "Title", 0), ("需关注状态", "State", 180), ("任务错误", "Error", 160) }) rows.Columns.Add(new DataGridTextColumn { Header = title, Binding = new Binding(key), Width = width == 0 ? new DataGridLength(1, DataGridLengthUnitType.Star) : new DataGridLength(width) });
        var footer = new StackPanel(); Grid.SetRow(footer, 2); root.Children.Add(footer); var buttons = new WrapPanel(); footer.Children.Add(buttons); var previous = SecondaryButton("上一页"); var next = SecondaryButton("下一页"); var info = new TextBlock { Margin = new Thickness(8) }; var open = SecondaryButton("查看补采进度"); var close = SecondaryButton("返回"); buttons.Children.Add(previous); buttons.Children.Add(next); buttons.Children.Add(info); buttons.Children.Add(open); buttons.Children.Add(close); var message = new TextBlock { TextWrapping = TextWrapping.Wrap }; footer.Children.Add(message);
        int page = 0; bool running = false; viewer.Content = root;
        async Task Refresh() { var data = await api.Get($"api/admin/dashboard/index-attention?page={page}&size=20"); rows.ItemsSource = data["items"]!.Items().Select(r => new { Id = r.Text("id"), Title = r.Text("targetLabel"), State = r.Text("attention") == "TASK_MISSING" ? "缺少当前采集任务" : Labels.IndexState(r.Text("attention")), Error = r.Text("errorCode") }).ToList(); if (rows.Items.Count > 0) rows.SelectedIndex = 0; long total = data.Number("total"); info.Text = $"{page + 1} / {Math.Max(1, (total + 19) / 20)} 页 · {total} 项"; previous.IsEnabled = page > 0; next.IsEnabled = (page + 1L) * 20 < total; }
        async Task Execute(Func<Task> action) { if (running) return; running = true; root.IsEnabled = false; message.Text = ""; try { await action(); } catch (Exception ex) { message.Text = ex.Message; } finally { running = false; root.IsEnabled = true; } }
        async Task Move(int offset) { int before = page; page = Math.Max(0, page + offset); try { await Refresh(); } catch { page = before; throw; } }
        previous.Click += async (_, _) => await Execute(() => Move(-1)); next.Click += async (_, _) => await Execute(() => Move(1));
        open.Click += async (_, _) => await Execute(async () => { if (rows.SelectedItem == null) throw new InvalidOperationException("请选择补采申请。"); string id = rows.SelectedItem.GetType().GetProperty("Id")!.GetValue(rows.SelectedItem)!.ToString()!; await ShowIndexProgress(id, viewer); await Refresh(); }); close.Click += (_, _) => viewer.Close(); viewer.Closing += (_, e) => { if (running) e.Cancel = true; }; await Refresh(); viewer.ShowDialog(); await LoadAdminDashboard();
    }
}
