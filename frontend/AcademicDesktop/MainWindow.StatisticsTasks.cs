using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Data;

namespace AcademicDesktop;

public partial class MainWindow
{
    private sealed class StatisticsTaskVm(JsonNode data)
    {
        public JsonNode Data { get; } = data;
        public string Id => Data.Text("id");
        public string Dataset => Data.Text("dataset") == "demo" ? "模拟资料" : "真实资料";
        public string State => StatisticsTaskState(Data.Text("state"));
        public long Revision => Data.Number("targetRevision");
        public string Updated => Data.Flag("stale") ? "目录已更新" : "与当前目录一致";
        public string Created => DisplayTime(Data, "createdAt");
    }
    private static string StatisticsTaskState(string state) => state switch { "PENDING" => "等待处理", "RUNNING" => "正在重建", "SUCCESS" => "已完成", "FAILED" => "失败，可核对后重试", _ => state };
    private static string StatisticsTaskScope(JsonNode task) => $"{(task.Text("dataset") == "demo" ? "模拟资料" : "真实资料")} · 目录版本 {task.Number("targetRevision")} · {(task.Flag("releaseAvailable") ? task.Flag("stale") ? "旧版本快照，当前目录已有更新" : "与当前目录一致" : "目标版本已失效，请新建任务")}";
    private Button StatisticsTaskButton(string label, string id)
    {
        var button = SecondaryButton(label); button.Margin = new Thickness(0, 0, 8, 6); AutomationProperties.SetAutomationId(button, id); return button;
    }
    private async void StatisticsTasksClick(object sender, RoutedEventArgs e) => await Run(ShowStatisticsTasks);
    private async Task ShowStatisticsTasks()
    {
        RequireAccount("ADMIN");
        var viewer = new Window { Title = "统计更新任务", Owner = this, Icon = Icon, Width = 1040, Height = 740, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new Grid { Margin = new Thickness(20) }; AutomationProperties.SetAutomationId(root, "StatisticsTasksRoot");
        foreach (var height in new[] { GridLength.Auto, GridLength.Auto, new GridLength(1, GridUnitType.Star), GridLength.Auto, GridLength.Auto }) root.RowDefinitions.Add(new() { Height = height });
        root.Children.Add(Text("提交声明范围的统计更新，后台完成后发布独立快照；失败保留此前成功结果。任务重试不累加已有计数。", 13));
        var actions = new WrapPanel { Margin = new Thickness(0, 10, 0, 6) }; Grid.SetRow(actions, 1); root.Children.Add(actions);
        var create = StatisticsTaskButton("新建范围任务", "StatisticsTaskCreate"); var recent = StatisticsTaskButton("沿用最近成功检索", "StatisticsTaskRecent"); var refresh = StatisticsTaskButton("刷新任务", "StatisticsTaskRefresh");
        foreach (var button in new[] { create, recent, refresh }) actions.Children.Add(button); recent.IsEnabled = activeQuery != null;
        var rows = new DataGrid { AutoGenerateColumns = false, IsReadOnly = true, RowHeight = double.NaN, MinRowHeight = 42, MinHeight = 100 }; AutomationProperties.SetAutomationId(rows, "StatisticsTasks"); Grid.SetRow(rows, 2); root.Children.Add(rows);
        foreach (var (title, key, width) in new[] { ("任务ID", "Id", 0), ("范围", "Dataset", 100), ("目录版本", "Revision", 85), ("处理状态", "State", 150), ("目录变化", "Updated", 140), ("提交时间", "Created", 160) })
        {
            var style = new Style(typeof(TextBlock)); style.Setters.Add(new Setter(TextBlock.TextWrappingProperty, TextWrapping.Wrap));
            rows.Columns.Add(new DataGridTextColumn { Header = title, Binding = new Binding(key), Width = width == 0 ? new DataGridLength(1, DataGridLengthUnitType.Star) : new DataGridLength(width), ElementStyle = style });
        }
        var details = new StackPanel { Margin = new Thickness(0, 10, 0, 0) }; Grid.SetRow(details, 3); root.Children.Add(details);
        var detail = new TextBox { IsReadOnly = true, Height = 150, TextWrapping = TextWrapping.Wrap, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; AutomationProperties.SetAutomationId(detail, "StatisticsTaskDetail"); details.Children.Add(detail);
        var resultActions = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) }; details.Children.Add(resultActions);
        var retry = StatisticsTaskButton("重试失败任务", "StatisticsTaskRetry"); var result = StatisticsTaskButton("查看本次统计", "StatisticsTaskResult"); var previousResult = StatisticsTaskButton("查看上次成功统计", "StatisticsTaskPreviousResult");
        foreach (var button in new[] { retry, result, previousResult }) resultActions.Children.Add(button);
        var footer = new WrapPanel(); Grid.SetRow(footer, 4); root.Children.Add(footer);
        var previous = StatisticsTaskButton("上一页", "StatisticsTaskPrevious"); var next = StatisticsTaskButton("下一页", "StatisticsTaskNext"); var info = Text("", 12); var close = StatisticsTaskButton("返回", "StatisticsTasksBack");
        footer.Children.Add(previous); footer.Children.Add(info); footer.Children.Add(next); footer.Children.Add(close);
        var message = Text("", 12, false, "#80591B"); AutomationProperties.SetAutomationId(message, "StatisticsTasksMessage"); details.Children.Add(message);
        viewer.Content = root; int selectedPage = 0; bool running = false, changing = false; JsonNode? selected = null;
        void ShowDetail(JsonNode? data)
        {
            selected = data; detail.DataContext = data;
            detail.Text = data == null ? "暂无任务。请先选择范围创建统计更新。" : $"任务 {data.Text("id")} · {StatisticsTaskState(data.Text("state"))}\n{StatisticsTaskScope(data)}\n提交 {DisplayTime(data, "createdAt")} · 开始 {DisplayTime(data, "startedAt")} · 完成 {DisplayTime(data, "completedAt")}\n" +
                (data.Text("parentTaskId").Length > 0 ? "重试前序任务 " + data.Text("parentTaskId") + "\n" : "") +
                (data.Text("errorCode").Length > 0 ? "失败原因：" + data.Text("errorCode") + " · " + data.Text("errorMessage") + "\n" : "") +
                (data["previousSuccess"] is JsonObject prior ? $"上次成功：{prior.Text("id")} · 版本 {prior.Number("targetRevision")} · 生成 {DisplayTime(prior["result"] ?? prior, "generatedAt")}\n" : "") +
                "固定筛选条件：\n" + data["filters"]?.ToJsonString(new System.Text.Json.JsonSerializerOptions { WriteIndented = true, Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping });
            retry.IsEnabled = data != null && data.Text("state") == "FAILED" && data.Flag("releaseAvailable");
            result.IsEnabled = data != null && data.Text("state") == "SUCCESS" && data.Flag("releaseAvailable") && data["result"] is JsonObject;
            previousResult.IsEnabled = data?["previousSuccess"] is JsonObject success && success.Flag("releaseAvailable") && success["result"] is JsonObject;
        }
        async Task Reload(int requestedPage, string? selectedId = null)
        {
            selectedId ??= selected?.Text("id"); var response = await api.Get($"api/admin/statistics/tasks?page={requestedPage}&size=20");
            var items = response["items"]!.Items().Select(item => new StatisticsTaskVm(item)).ToList(); var chosen = items.FirstOrDefault(item => item.Id == selectedId) ?? items.FirstOrDefault();
            var data = chosen == null ? null : await api.Get("api/admin/statistics/tasks/" + Uri.EscapeDataString(chosen.Id));
            changing = true; try { rows.ItemsSource = items; rows.SelectedItem = chosen; } finally { changing = false; }
            selectedPage = requestedPage; ShowDetail(data); long totalTasks = response.Number("total");
            info.Text = $"第 {selectedPage + 1}/{Math.Max(1, (totalTasks + 19) / 20)} 页 · 共 {totalTasks:N0} 个任务"; previous.IsEnabled = selectedPage > 0; next.IsEnabled = (selectedPage + 1L) * 20 < totalTasks;
        }
        async Task Execute(Func<Task> action)
        {
            if (running) return; running = true; root.IsEnabled = false; message.Text = "";
            try { RequireAccount("ADMIN"); await action(); }
            catch (Exception ex) { message.Text = "操作未完成，保留上一可用结果：" + ex.Message; }
            finally { running = false; root.IsEnabled = true; }
        }
        create.Click += async (_, _) => await Execute(async () => { var created = await CreateStatisticsTask(viewer, false); if (created != null) await Reload(0, created.Text("id")); });
        recent.Click += async (_, _) => await Execute(async () => { var created = await CreateStatisticsTask(viewer, true); if (created != null) await Reload(0, created.Text("id")); });
        refresh.Click += async (_, _) => await Execute(() => Reload(selectedPage)); previous.Click += async (_, _) => await Execute(() => Reload(selectedPage - 1)); next.Click += async (_, _) => await Execute(() => Reload(selectedPage + 1));
        rows.SelectionChanged += async (_, _) => { if (!changing && !running && rows.SelectedItem is StatisticsTaskVm task) await Execute(async () => ShowDetail(await api.Get("api/admin/statistics/tasks/" + Uri.EscapeDataString(task.Id)))); };
        retry.Click += async (_, _) => await Execute(async () => { if (selected == null) return; var created = await api.Post("api/admin/statistics/tasks/" + Uri.EscapeDataString(selected.Text("id")) + "/retry", new { }); await Reload(0, created.Text("id")); });
        result.Click += async (_, _) => await Execute(async () => { if (selected != null) await ShowStatisticsSnapshot(selected, viewer); });
        previousResult.Click += async (_, _) => await Execute(async () => { if (selected?["previousSuccess"] is JsonObject success) await ShowStatisticsSnapshot(success, viewer); });
        close.Click += (_, _) => viewer.Close(); viewer.Closing += (_, e) => { if (running) e.Cancel = true; }; await Reload(0); viewer.ShowDialog();
    }

    private Task<JsonNode?> CreateStatisticsTask(Window owner, bool useRecent)
    {
        JsonNode? created = null;
        var editor = new RequestEditor(owner, useRecent ? "沿用成功检索重建统计" : "新建统计更新任务", "选择统计范围。空目录版本表示提交时的最新公开版本；任务受理后固定该版本，结果和明细均使用其原始条件。", true, "提交统计更新");
        if (useRecent)
        {
            if (activeQuery == null) throw new InvalidOperationException("尚无成功成果检索，请先新建范围任务。");
            string query = StatisticsTaskWithoutPaging(activeQuery); editor.TextField("最近成功检索的完整条件", string.Join("\n", query.Split('&').Select(Uri.UnescapeDataString)), 20000, false, true);
            editor.SaveAction = async () => created = await api.Post("api/admin/statistics/tasks?" + query, new { });
        }
        else
        {
            var dataset = new ComboBox { ItemsSource = new[] { new ReferenceItem("real", "真实资料"), new ReferenceItem("demo", "模拟资料") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedValue = DataScope }; editor.AddField("统计数据范围", dataset);
            var type = new ComboBox { ItemsSource = new[] { new ReferenceItem("", "全部成果类型"), new ReferenceItem("PAPER", "论文"), new ReferenceItem("PATENT", "授权专利"), new ReferenceItem("PROJECT", "科研项目"), new ReferenceItem("AWARD", "获奖") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0 }; editor.AddField("成果类型", type);
            var query = editor.TextField("成果关键词", "", 500, true); var institution = editor.TextField("署名机构独立ID（可空）", "", 80, true); var scholar = editor.TextField("学者独立ID（可空）", "", 80, true); var field = editor.TextField("领域名称（可空）", "", 100, true);
            var from = editor.TextField("起始成果年（可空）", "", 4, true); var to = editor.TextField("截止成果年（可空）", "", 4, true); var revision = editor.TextField("公开目录版本（可空）", "", 20, true);
            var exclude = new CheckBox { Content = "排除撤稿 / 失效成果" }; editor.AddField("撤稿范围", exclude);
            editor.SaveAction = async () =>
            {
                var values = new List<KeyValuePair<string, string>> { new("dataset", SelectedId(dataset)), new("type", SelectedId(type)), new("q", query.Text.Trim()), new("excludeRetracted", exclude.IsChecked == true ? "true" : "false") };
                foreach (var (key, box) in new[] { ("institution", institution), ("scholar", scholar), ("field", field), ("from", from), ("to", to), ("revision", revision) }) if (box.Text.Trim().Length > 0) values.Add(new(key, box.Text.Trim()));
                string criteria = string.Join("&", values.Select(pair => Uri.EscapeDataString(pair.Key) + "=" + Uri.EscapeDataString(pair.Value))); created = await api.Post("api/admin/statistics/tasks?" + criteria, new { });
            };
        }
        return Task.FromResult(editor.ShowDialog() == true ? created : null);
    }
    private static string StatisticsTaskWithoutPaging(string query) => string.Join("&", query.Split('&', StringSplitOptions.RemoveEmptyEntries).Where(part => Uri.UnescapeDataString(part.Split('=', 2)[0]) is not ("page" or "size")));

    private static string StatisticsSnapshotQuery(JsonNode snapshot)
    {
        var filters = snapshot["filters"] ?? throw new InvalidOperationException("统计快照缺少固定条件，无法打开明细。"); var values = new List<KeyValuePair<string, string>>();
        void Add(string key, string? value) { if (!string.IsNullOrEmpty(value)) values.Add(new(key, value)); }
        foreach (string key in new[] { "q", "dataset", "from", "to", "excludeRetracted" }) Add(key, filters[key]?.ToString());
        if (filters["criteria"] is JsonObject criteria)
        {
            foreach (var (plural, key) in new[] { ("types", "type"), ("scholars", "scholar"), ("institutions", "institution"), ("fields", "field"), ("venues", "venue"), ("publishers", "publisher"), ("oa", "oa") }) if (criteria[plural] is JsonArray items) foreach (var item in items) Add(key, item?.ToString());
            foreach (string key in new[] { "includeDescendants", "institutionScope" }) Add(key, criteria[key]?.ToString());
            if (criteria["attributes"] is JsonObject attributes) foreach (var pair in attributes) if (pair.Value is JsonArray terms) foreach (var item in terms) Add(pair.Key, item?.ToString());
        }
        else foreach (string key in new[] { "type", "scholar", "institution", "field" }) Add(key, filters[key]?.ToString());
        values.Add(new("revision", snapshot.Number("targetRevision").ToString())); return string.Join("&", values.Select(pair => Uri.EscapeDataString(pair.Key) + "=" + Uri.EscapeDataString(pair.Value)));
    }
    private Task ShowStatisticsSnapshot(JsonNode snapshot, Window owner)
    {
        if (!snapshot.Flag("releaseAvailable") || snapshot["result"] is not JsonObject data || data.Number("revision") != snapshot.Number("targetRevision")) throw new InvalidOperationException("该快照的固定版本已不可用，请新建范围任务。");
        var viewer = new Window { Title = "统计快照结果", Owner = owner, Icon = Icon, Width = 820, Height = 720, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new StackPanel { Margin = new Thickness(22) }; panel.Children.Add(Text(StatisticsTaskScope(snapshot) + "\n生成时间 " + DisplayTime(data, "generatedAt"), 14, true));
        var metrics = data["metrics"]!; var summary = Text($"规范成果 {metrics.Number("total")} 项 · 论文 {metrics.Number("papers")} 篇 · 引用已知 {metrics.Number("citationKnown")} / {metrics.Number("papers")} 篇 · 开放论文 {metrics.Number("openPapers")} 篇", 16, true); summary.DataContext = snapshot; AutomationProperties.SetAutomationId(summary, "StatisticsSnapshotSummary"); panel.Children.Add(summary);
        var open = StatisticsTaskButton("打开同条件同版成果明细", "StatisticsSnapshotWorks"); panel.Children.Add(open); var message = Text("", 12, false, "#80591B"); panel.Children.Add(message);
        open.Click += async (_, _) => { open.IsEnabled = false; message.Text = ""; try { await ShowStatisticsSnapshotWorks(snapshot, viewer); } catch (Exception ex) { message.Text = "统计明细未打开，保留当前快照：" + ex.Message; } finally { open.IsEnabled = true; } };
        AddPersonalDistributions(panel, data); panel.Children.Add(Text(data.Text("notes"), 12)); var close = StatisticsTaskButton("返回任务", "StatisticsSnapshotBack"); close.Click += (_, _) => viewer.Close(); panel.Children.Add(close);
        viewer.Content = new ScrollViewer { Content = panel, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; viewer.ShowDialog(); return Task.CompletedTask;
    }
    private async Task ShowStatisticsSnapshotWorks(JsonNode snapshot, Window owner)
    {
        var viewer = new Window { Title = "统计快照成果明细", Owner = owner, Icon = Icon, Width = 980, Height = 620, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new Grid { Margin = new Thickness(20) }; foreach (var height in new[] { GridLength.Auto, new GridLength(1, GridUnitType.Star), GridLength.Auto }) root.RowDefinitions.Add(new() { Height = height }); root.Children.Add(Text(StatisticsTaskScope(snapshot) + "\n使用该统计任务保存的全部条件与版本，当前搜索输入不改变此明细。", 13));
        var rows = new DataGrid { AutoGenerateColumns = false, IsReadOnly = true }; AutomationProperties.SetAutomationId(rows, "StatisticsSnapshotWorkRows"); Grid.SetRow(rows, 1); root.Children.Add(rows);
        foreach (var (title, key, width) in new[] { ("成果", "Title", 0), ("类型", "TypeLabel", 100), ("成果时间", "DateLabel", 130) }) rows.Columns.Add(new DataGridTextColumn { Header = title, Binding = new Binding(key), Width = width == 0 ? new DataGridLength(1, DataGridLengthUnitType.Star) : new DataGridLength(width) });
        var footer = new StackPanel(); Grid.SetRow(footer, 2); root.Children.Add(footer); var buttons = new WrapPanel(); footer.Children.Add(buttons);
        var previous = StatisticsTaskButton("上一页", "StatisticsWorksPrevious"); var next = StatisticsTaskButton("下一页", "StatisticsWorksNext"); var open = StatisticsTaskButton("查看所选成果", "StatisticsWorksOpen"); var close = StatisticsTaskButton("返回统计", "StatisticsWorksBack"); var info = Text("", 12); foreach (var button in new[] { previous, next, open, close }) buttons.Children.Add(button); footer.Children.Add(info); var message = Text("", 12, false, "#80591B"); footer.Children.Add(message);
        viewer.Content = root; int current = 0; bool running = false; string query = StatisticsSnapshotQuery(snapshot);
        async Task Refresh(int requested)
        {
            var response = await api.Get("api/works?" + query + $"&page={requested}&size=20"); if (response.Number("revision") != snapshot.Number("targetRevision")) throw new InvalidOperationException("成果明细版本与统计快照不一致。");
            rows.ItemsSource = response["items"]!.Items().Select(item => new WorkVm(item)).ToList(); if (rows.Items.Count > 0) rows.SelectedIndex = 0;
            current = requested; long count = response.Number("total"); previous.IsEnabled = current > 0; next.IsEnabled = (current + 1L) * 20 < count && (current + 1L) * 20 <= 10000; info.Text = $"共 {count:N0} 项 · 第 {current + 1}/{Math.Max(1, (count + 19) / 20)} 页 · 固定目录版本 {response.Number("revision")}";
        }
        async Task Execute(Func<Task> action) { if (running) return; running = true; root.IsEnabled = false; message.Text = ""; try { await action(); } catch (Exception ex) { message.Text = "明细未更新，保留上次成功页：" + ex.Message; } finally { running = false; root.IsEnabled = true; } }
        previous.Click += async (_, _) => await Execute(() => Refresh(current - 1)); next.Click += async (_, _) => await Execute(() => Refresh(current + 1)); open.Click += async (_, _) => await Execute(async () => { if (rows.SelectedItem is WorkVm work) await ShowIndexPublicResult(work.Id, viewer, snapshot.Number("targetRevision")); });
        close.Click += (_, _) => viewer.Close(); viewer.Closing += (_, e) => { if (running) e.Cancel = true; }; await Refresh(0); viewer.ShowDialog();
    }
}
