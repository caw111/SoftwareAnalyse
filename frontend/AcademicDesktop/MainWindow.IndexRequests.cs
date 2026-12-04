using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Data;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void NewIndexApplication(object sender, RoutedEventArgs e) => await Run(() => ShowIndexEditor());
    private async void InspectIndexApplication(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        var selected = ((Button)sender).Tag?.ToString() == "review" ? ReviewGrid.SelectedItem : MyClaims.SelectedItem;
        if (selected is not ClaimVm claim || claim.Data.Text("kind") != "INDEX") throw new InvalidOperationException("请选择补采申请。");
        await ShowIndexProgress(claim.Id);
    });
    private async Task ShowIndexEditor(string? id = null)
    {
        RequireAccount("RESEARCHER");
        var claim = id == null ? null : await api.Get("api/claims/" + id);
        var scope = claim?["indexRequest"]?["scope"];
        bool editable = claim == null || claim.Text("state") is "DRAFT" or "NEED_MORE_INFO";
        var editor = new RequestEditor(this, "论文补采申请", "可申请单篇、期次、期刊或会议的Crossref元数据。来源链接用于核验，预算到量仅表示部分扫描；审核批准与实际收录分别跟踪。\n" + (claim == null ? "" : Labels.State(claim.Text("state")) + " · " + claim.Text("reason")), editable);
        var kind = new ComboBox { ItemsSource = new[] { new ReferenceItem("PAPER", "单篇论文"), new ReferenceItem("ISSUE", "期次"), new ReferenceItem("JOURNAL", "期刊"), new ReferenceItem("CONFERENCE", "会议") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", IsEnabled = editable };
        kind.SelectedValue = scope?.Text("kind") ?? "PAPER"; editor.AddField("补采类型 *", kind);
        var doi = editor.TextField("DOI（单篇定位目标，其他类型仅作参考）", scope?.Text("doi") ?? "", 300, editable);
        var issn = editor.TextField("ISSN（可选，例如 0098-5589）", scope?.Text("issn") ?? "", 9, editable);
        var paperTitle = editor.TextField("论文标题（单篇必填）", scope?.Text("paperTitle") ?? "", 1000, editable);
        var container = editor.TextField("期刊 / 会议名称（期刊可用ISSN代替）", scope?.Text("containerTitle") ?? "", 300, editable);
        var year = editor.TextField("出版年度（期次必填，其余可空）", scope?.Text("year") ?? "", 4, editable);
        var volume = editor.TextField("卷（期次必填）", scope?.Text("volume") ?? "", 40, editable);
        var issue = editor.TextField("期（期次必填）", scope?.Text("issue") ?? "", 40, editable);
        var url = editor.TextField("源站页面 *（http:// 或 https://）", scope?.Text("sourceUrl") ?? "", 2048, editable);
        var publisher = editor.TextField("出版社（可空，填写后进一步限制匹配范围）", scope?.Text("publisher") ?? "", 300, editable);
        var budget = editor.TextField("本次原始记录预算（1–10000，到量未扫描完会标记部分完成）", scope?.Text("maxRecords") ?? "1000", 5, editable);
        var evidence = editor.TextField("申请说明与依据 *（仅本人和审核员可见）", claim?.Text("evidence") ?? "", 8000, editable, true);
        void UpdateKind()
        {
            bool isIssue = SelectedId(kind) == "ISSUE"; volume.IsEnabled = issue.IsEnabled = editable && isIssue;
            if (!isIssue && editable) { volume.Clear(); issue.Clear(); }
        }
        kind.SelectionChanged += (_, _) => UpdateKind(); UpdateKind();
        editor.SaveAction = async () =>
        {
            int? publicationYear = null;
            if (!string.IsNullOrWhiteSpace(year.Text))
            {
                if (!int.TryParse(year.Text, out int value) || value < 1000 || value > 2200) throw new InvalidOperationException("出版年度须为1000至2200的整数。");
                publicationYear = value;
            }
            if (!int.TryParse(budget.Text, out int records) || records < 1 || records > 10000) throw new InvalidOperationException("记录预算须为1至10000。");
            var details = new { scope = new { kind = SelectedId(kind), doi = doi.Text, issn = issn.Text, paperTitle = paperTitle.Text, containerTitle = container.Text,
                year = publicationYear, volume = volume.Text, issue = issue.Text, sourceUrl = url.Text, publisher = publisher.Text, maxRecords = records }, evidence = evidence.Text };
            var saved = id == null ? await api.Post("api/index-applications", details) : await api.Post("api/index-applications/" + id, new { version = claim!.Number("version"), details }); id = saved.Text("id");
        };
        if (editor.ShowDialog() != true) return;
        claimsPage = 0; SwitchPage(6); await LoadMine(); MyClaims.SelectedItem = MyClaims.Items.OfType<ClaimVm>().FirstOrDefault(item => item.Id == id);
        ShowMessage("补采草稿已保存，请在“我的申请”提交审核；可通过“查看补采 / 进度”检查来源和执行结果。");
    }
    private static string IndexScopeSummary(JsonNode scope) => $"\n类型：{Labels.IndexKind(scope.Text("kind"))}\n论文：{scope.Text("paperTitle")}\nDOI：{scope.Text("doi")}\nISSN：{scope.Text("issn")}\n期刊/会议：{scope.Text("containerTitle")}\n出版年度：{scope.Text("year", "不限")} · 卷 {scope.Text("volume")} · 期 {scope.Text("issue")}\n出版社：{scope.Text("publisher", "不限")}\n来源：{scope.Text("sourceUrl")}\n原始记录预算：{scope.Text("maxRecords")}\n";
    private static string IndexRequestSummary(JsonNode data)
    {
        if (data["indexRequest"] is not JsonNode index) return "";
        var precheck = index["precheck"];
        return IndexScopeSummary(index["scope"]!) + "处理进度：" + Labels.IndexState(index.Text("processingState")) + "\n预检查：" + (precheck?.Text("message") ?? "尚未检查") + "\n";
    }
    private async Task ShowIndexProgress(string id, Window? owner = null)
    {
        RequireAccount();
        var data = await api.Get("api/index-applications/" + id);
        var dialog = new Window { Title = "补采申请与进度", Owner = owner ?? this, Icon = Icon, Width = 920, Height = 760, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new Grid { Margin = new Thickness(20) };
        foreach (var height in new[] { GridLength.Auto, GridLength.Auto, new GridLength(1, GridUnitType.Star), GridLength.Auto, GridLength.Auto }) root.RowDefinitions.Add(new RowDefinition { Height = height });
        var heading = Text("", 16, true); root.Children.Add(heading);
        var toolbar = new WrapPanel { Margin = new Thickness(0, 8, 0, 10) }; Grid.SetRow(toolbar, 1); root.Children.Add(toolbar);
        var refresh = new Button { Content = "刷新进度" }; var edit = SecondaryButton("修改申请资料"); var precheck = SecondaryButton("检查来源");
        var auto = new CheckBox { Content = "每5秒刷新", IsChecked = true, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8) };
        toolbar.Children.Add(refresh); toolbar.Children.Add(edit); toolbar.Children.Add(precheck); toolbar.Children.Add(auto);
        var tabs = new TabControl(); Grid.SetRow(tabs, 2); root.Children.Add(tabs);
        var resultsPanel = new Grid(); resultsPanel.RowDefinitions.Add(new RowDefinition()); resultsPanel.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var results = new DataGrid { MinHeight = 100 };
        results.Columns.Add(new DataGridTextColumn { Header = "公开成果", Binding = new Binding("Title"), Width = new DataGridLength(1, DataGridLengthUnitType.Star) });
        results.Columns.Add(new DataGridTextColumn { Header = "DOI", Binding = new Binding("Identifier"), Width = 240 });
        results.Columns.Add(new DataGridTextColumn { Header = "年度", Binding = new Binding("DateLabel"), Width = 80 }); resultsPanel.Children.Add(results);
        var pager = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) }; Grid.SetRow(pager, 1); resultsPanel.Children.Add(pager);
        var previous = SecondaryButton("上一页"); var next = SecondaryButton("下一页"); var pageInfo = Text("", 12); var open = new Button { Content = "打开所选成果" };
        pager.Children.Add(previous); pager.Children.Add(pageInfo); pager.Children.Add(next); pager.Children.Add(open);
        tabs.Items.Add(new TabItem { Header = "公开结果", Content = resultsPanel });
        var description = new TextBox { IsReadOnly = true, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, VerticalContentAlignment = VerticalAlignment.Top, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        tabs.Items.Add(new TabItem { Header = "范围、审核与执行记录", Content = description });
        var control = new StackPanel { Visibility = IsAdmin ? Visibility.Visible : Visibility.Collapsed, Margin = new Thickness(0, 10, 0, 0) }; Grid.SetRow(control, 3); root.Children.Add(control);
        control.Children.Add(Text("管理员处理依据（必填）；接续不改变原申请范围。无DOI单篇可在任务结束后确认所选候选。", 12));
        var reason = new TextBox { MaxLength = 2000, Height = 48, TextWrapping = TextWrapping.Wrap }; control.Children.Add(reason);
        var actions = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) }; control.Children.Add(actions);
        var stop = SecondaryButton("停止采集"); var retry = new Button { Content = "接续 / 重试" }; var select = new Button { Content = "确认所选候选" };
        var budget = new TextBox { Text = data["scope"]!.Text("maxRecords"), Width = 80, MaxLength = 5 }; actions.Children.Add(Text("接续预算", 12)); actions.Children.Add(budget); actions.Children.Add(stop); actions.Children.Add(retry); actions.Children.Add(select);
        var message = Text("预览不是收录结果；部分完成不代表整个申请范围已扫描完。", 12); Grid.SetRow(message, 4); root.Children.Add(message);
        dialog.Content = root; int page = 0; bool running = false, editAfterClose = false;
        async Task Refresh()
        {
            string selected = (results.SelectedItem as WorkVm)?.Id ?? "";
            data = await api.Get("api/index-applications/" + id);
            var response = await api.Get($"api/index-applications/{id}/results?page={page}&size=20");
            long total = response.Number("total");
            if (page > 0 && (long)page * 20 >= total) { page = (int)Math.Max(0, (total - 1) / 20); response = await api.Get($"api/index-applications/{id}/results?page={page}&size=20"); }
            results.ItemsSource = response["items"]!.Items().Select(item => new WorkVm(item)).ToList(); results.SelectedItem = results.Items.OfType<WorkVm>().FirstOrDefault(item => item.Id == selected);
            heading.Text = Labels.IndexState(data.Text("processingState")) + $" · 公开结果 {data.Number("resultCount")} 条 · 处理版本 {data.Number("processingVersion")}";
            pageInfo.Text = $"{page + 1} / {Math.Max(1, (total + 19) / 20)} 页 · 实时结果 "; previous.IsEnabled = page > 0; next.IsEnabled = (page + 1L) * 20 < total;
            bool canEdit = !IsAdmin && data.Text("claimState") is "DRAFT" or "NEED_MORE_INFO"; edit.Visibility = precheck.Visibility = canEdit ? Visibility.Visible : Visibility.Collapsed;
            var tasks = data["tasks"]!.Items().ToList(); var last = tasks.LastOrDefault(); bool approved = data.Text("claimState") == "APPROVED";
            stop.IsEnabled = approved && last != null && last.Text("state") is not ("SUCCESS" or "STOPPED");
            retry.IsEnabled = approved && last != null && tasks.Count < 4 && (last.Text("state") is "FAILED" or "STOPPED" || last.Text("completionReason") == "LIMIT_REACHED");
            select.IsEnabled = approved && data["scope"]!.Text("kind") == "PAPER" && data["scope"]!.Text("doi") == "" && last != null && last.Text("state") is "SUCCESS" or "FAILED" or "STOPPED";
            description.Text = IndexScopeSummary(data["scope"]!) + "审核：" + Labels.State(data.Text("claimState")) + " · " + data.Text("reviewReason") + "\n预检查：" + data["precheck"]?.Text("message", "尚未检查") + "\n已确认目标：" + data.Text("selectedWorkId", "无") + "\n\n执行记录：\n" +
                string.Join("\n\n", tasks.Select(task => $"第 {task.Number("sequenceNo")} 次 · {CrawlDisplay.State(task.Text("state"))}\n原始记录 {task.Number("received")}，新增 {task.Number("inserted")}，排除 {task.Number("excluded")}，冲突 {task.Number("conflicts")}\n{task.Text("errorMessage")}\n开始 {DisplayTime(task, "createdAt")} · 结束 {DisplayTime(task, "completedAt")}"));
        }
        async Task Execute(Func<Task> operation)
        {
            if (running) return; running = true; root.IsEnabled = false;
            try { await operation(); message.Text = "已更新；预检查或审核通过均不替代实际公开结果。"; }
            catch (Exception ex) { message.Text = ex.Message; }
            finally { running = false; root.IsEnabled = true; }
        }
        async Task Action(string action)
        {
            if (string.IsNullOrWhiteSpace(reason.Text)) throw new InvalidOperationException("请填写处理依据。");
            int? records = null;
            if (action == "RETRY") { if (!int.TryParse(budget.Text, out int value) || value < 1 || value > 10000) throw new InvalidOperationException("接续预算须为1至10000。"); records = value; }
            string? workId = null;
            if (action == "SELECT_RESULT") { if (results.SelectedItem is not WorkVm work) throw new InvalidOperationException("请选择实际得到的公开候选。"); workId = work.Id; }
            await api.Post("api/index-applications/" + id + "/actions", new { version = data.Number("processingVersion"), action, reason = reason.Text, workId, maxRecords = records }); await Refresh();
        }
        refresh.Click += async (_, _) => await Execute(Refresh);
        previous.Click += async (_, _) => await Execute(async () => { page = Math.Max(0, page - 1); await Refresh(); });
        next.Click += async (_, _) => await Execute(async () => { page++; await Refresh(); });
        precheck.Click += async (_, _) => await Execute(async () => { await api.Post("api/index-applications/" + id + "/precheck", new { version = data.Number("claimVersion") }); await Refresh(); });
        edit.Click += (_, _) => { editAfterClose = true; dialog.Close(); };
        stop.Click += async (_, _) => await Execute(() => Action("STOP")); retry.Click += async (_, _) => await Execute(() => Action("RETRY")); select.Click += async (_, _) => await Execute(() => Action("SELECT_RESULT"));
        open.Click += async (_, _) => await Execute(async () => { if (results.SelectedItem is not WorkVm work) throw new InvalidOperationException("请选择公开结果。"); await ShowIndexPublicResult(work.Id, dialog); });
        var timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(5) }; timer.Tick += async (_, _) => { if (auto.IsChecked == true && !running && !reason.IsKeyboardFocusWithin && !budget.IsKeyboardFocusWithin) await Execute(Refresh); };
        dialog.Closing += (_, e) => { if (running) e.Cancel = true; }; await Refresh(); timer.Start();
        try { dialog.ShowDialog(); } finally { timer.Stop(); }
        if (editAfterClose) await ShowIndexEditor(id);
        else if (!IsAdmin) await LoadMine();
    }
    private async Task ShowIndexPublicResult(string id, Window owner, long? revision = null)
    {
        JsonNode work;
        try { work = await api.Get("api/works/" + id + (revision == null ? "" : "?revision=" + revision)); }
        catch (Exception ex) { MarkCatalogUnavailable(ex); throw; }
        var viewer = new Window { Title = "公开成果详情", Owner = owner, Icon = Icon, Width = 700, Height = 650, MaxHeight = SystemParameters.WorkArea.Height - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new StackPanel { Margin = new Thickness(24) }; panel.Children.Add(Text(work.Text("title"), 20, true)); panel.Children.Add(Text(Labels.Type(work.Text("type")) + " · " + work.Text("venue") + " · " + work.Text("dateValue", "时间未知") + "\n" + work.Text("doi", work.Text("identifier", "无公开编号")), 13));
        if (work.Flag("merged")) panel.Children.Add(Text($"原ID {id} 已归并至 {work.Text("id")}。", 12, true));
        if (work.Text("lifecycleState") == "RETRACTED") panel.Children.Add(Text("已撤稿 / 已失效，请核查原始证据。", 14, true, "#B04733"));
        panel.Children.Add(Text(string.Join("、", work["contributors"]!.Items().Select(person => person.Text("name"))), 13));
        AddContributorLinks(panel, work, viewer);
        AddPaperAccess(panel, work, viewer);
        panel.Children.Add(Text(work.Text("abstractText", "未提供摘要"), 13));
        foreach (var source in work["sources"]!.Items()) { string url = source.Text("sourceUrl"); var link = SecondaryButton("来源：" + source.Text("sourceName")); link.Click += (_, _) => OpenLink(url); panel.Children.Add(link); }
        var close = SecondaryButton("返回"); close.Click += (_, _) => viewer.Close(); panel.Children.Add(close);
        viewer.Content = new ScrollViewer { Content = panel, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; viewer.ShowDialog();
    }
}
