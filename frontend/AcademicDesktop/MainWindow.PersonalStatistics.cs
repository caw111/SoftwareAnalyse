using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Data;

namespace AcademicDesktop;

public partial class MainWindow
{
    private void AddContributorLinks(Panel panel, JsonNode work, Window owner)
    {
        foreach (var person in work["contributors"]!.Items().Where(p => p.Text("scholarId") != "").DistinctBy(p => p.Text("scholarId")))
        {
            string id = person.Text("scholarId"); var link = SecondaryButton("学者门户：" + person.Text("name") + " · " + id);
            AutomationProperties.SetAutomationId(link, "ScholarPortal:" + id);
            link.Click += async (_, _) =>
            {
                link.IsEnabled = false;
                try { await ShowScholarPortal(id, owner, work.Number("revision")); }
                catch (Exception ex) { MarkCatalogUnavailable(ex); MessageBox.Show(owner, ex.Message, "无法打开门户"); }
                finally { link.IsEnabled = true; }
            };
            panel.Children.Add(link);
        }
    }
    private static string PersonalMetricSummary(JsonNode data)
    {
        var m = data["metrics"]!;
        return $"确认成果 {m.Number("total")} 项 · 论文 {m.Number("papers")} 篇 · 引用已知 {m.Number("citationKnown")} / {m.Number("papers")} 篇 · 开放论文 {m.Number("openPapers")} 篇（未知 {m.Number("oaUnknown")} 篇）";
    }
    private void AddPersonalDistributions(Panel panel, JsonNode data)
    {
        panel.Children.Add(Text("成果类型", 14, true)); var types = new StackPanel(); panel.Children.Add(types);
        DrawBars(types, data["types"]!.Items().Select(i => (Labels.Type(i.Text("type")), i.Number("count"))));
        panel.Children.Add(Text("年度分布", 14, true)); var years = new StackPanel(); panel.Children.Add(years);
        DrawBars(years, data["years"]!.Items().Select(i => (i.Text("year", "年份未知"), i.Number("count"))));
        panel.Children.Add(Text("引用来源与覆盖", 14, true));
        var citations = data["citations"]!.Items().ToList();
        panel.Children.Add(Text(citations.Count == 0 ? "暂无已知引用数据；未知值不视为零。" : string.Join("\n", citations.Select(i => $"{i.Text("source", "来源未说明")}：{i.Number("count")} 次，覆盖 {i.Number("covered")} 篇论文")), 12));
    }
    private async Task ShowScholarPortal(string id, Window owner, long? revision = null)
    {
        var viewer = new Window { Title = "学者公开门户", Owner = owner, Icon = Icon, Width = 1000, Height = 760, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new Grid { Margin = new Thickness(22) }; root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) }); root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var heading = new TextBlock { TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 14) }; root.Children.Add(heading);
        var tabs = new TabControl(); Grid.SetRow(tabs, 1); root.Children.Add(tabs);
        var worksPanel = new Grid(); worksPanel.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); worksPanel.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) }); worksPanel.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var sections = new ComboBox { ItemsSource = new[] { "审核确认成果", "来源署名候选" }, SelectedIndex = 0, Margin = new Thickness(0, 0, 0, 10) }; AutomationProperties.SetAutomationId(sections, "PortalSection"); worksPanel.Children.Add(sections);
        var rows = new DataGrid { AutoGenerateColumns = false, IsReadOnly = true }; Grid.SetRow(rows, 1); worksPanel.Children.Add(rows);
        foreach (var column in new[] { ("成果名称", "Title", 1d), ("类型", "TypeLabel", 0d), ("时间", "DateLabel", 0d) }) rows.Columns.Add(new DataGridTextColumn { Header = column.Item1, Binding = new Binding(column.Item2), Width = column.Item3 == 1 ? new DataGridLength(1, DataGridLengthUnitType.Star) : new DataGridLength(120) });
        var paging = new WrapPanel { Margin = new Thickness(0, 10, 0, 0) }; Grid.SetRow(paging, 2); worksPanel.Children.Add(paging);
        var previous = SecondaryButton("上一页"); var info = new TextBlock { Margin = new Thickness(8) }; var next = SecondaryButton("下一页"); var open = SecondaryButton("查看所选成果"); paging.Children.Add(previous); paging.Children.Add(info); paging.Children.Add(next); paging.Children.Add(open);
        var statistics = new StackPanel { Margin = new Thickness(12) };
        tabs.Items.Add(new TabItem { Header = "成果分区", Content = worksPanel }); tabs.Items.Add(new TabItem { Header = "确认成果统计", Content = new ScrollViewer { Content = statistics, VerticalScrollBarVisibility = ScrollBarVisibility.Auto } });
        var footer = new StackPanel { Margin = new Thickness(0, 12, 0, 0) }; Grid.SetRow(footer, 2); root.Children.Add(footer); var message = new TextBlock { TextWrapping = TextWrapping.Wrap }; footer.Children.Add(message);
        var buttons = new WrapPanel(); var refresh = SecondaryButton("刷新当前确认关系"); var back = SecondaryButton("返回"); buttons.Children.Add(refresh); buttons.Children.Add(back); footer.Children.Add(buttons);
        viewer.Content = root; int portalPage = 0; long? selectedRevision = revision; bool running = false;
        async Task Refresh()
        {
            var data = await api.Get($"api/scholars/{Uri.EscapeDataString(id)}/portal?section={(sections.SelectedIndex == 0 ? "confirmed" : "candidates")}&page={portalPage}&size=20" + (selectedRevision == null ? "" : "&revision=" + selectedRevision));
            selectedRevision = data["works"]!.Number("revision"); var scholar = data["scholar"]!;
            heading.Text = scholar.Text("name") + " · " + id + " · " + (scholar.Flag("simulated") ? "模拟资料" : "真实资料") + "\n" + scholar.Text("institutionName", "机构未知") + "\n" + scholar.Text("bio") + "\n" + PersonalMetricSummary(data["statistics"]!) + $" · 来源候选 {data.Number("candidateTotal")} 项";
            rows.ItemsSource = data["works"]!["items"]!.Items().Select(w => new WorkVm(w)).ToList(); if (rows.Items.Count > 0) rows.SelectedIndex = 0;
            long count = data["works"]!.Number("total"); info.Text = $"{portalPage + 1} / {Math.Max(1, (count + 19) / 20)} 页 · {count} 项"; previous.IsEnabled = portalPage > 0; next.IsEnabled = (portalPage + 1L) * 20 < count && (portalPage + 1L) * 20 <= 10000;
            statistics.Children.Clear(); statistics.Children.Add(Text(PersonalMetricSummary(data["statistics"]!), 15, true)); AddPersonalDistributions(statistics, data["statistics"]!);
            message.Text = $"目录版本 {selectedRevision}。" + data.Text("notes");
        }
        async Task Execute(Func<Task> action) { if (running) return; running = true; root.IsEnabled = false; try { await action(); } catch (Exception ex) { message.Text = ex.Message; } finally { root.IsEnabled = true; running = false; } }
        sections.SelectionChanged += async (_, _) => await Execute(async () => { portalPage = 0; await Refresh(); });
        previous.Click += async (_, _) => await Execute(async () => { portalPage--; await Refresh(); }); next.Click += async (_, _) => await Execute(async () => { portalPage++; await Refresh(); });
        refresh.Click += async (_, _) => await Execute(Refresh);
        open.Click += async (_, _) => await Execute(async () => { if (rows.SelectedItem is WorkVm work) await ShowIndexPublicResult(work.Id, viewer, selectedRevision); });
        back.Click += (_, _) => viewer.Close(); viewer.Closing += (_, e) => { if (running) e.Cancel = true; };
        await Refresh(); viewer.ShowDialog();
    }
    private async void MyStatisticsClick(object sender, RoutedEventArgs e) => await Run(ShowMyStatistics);
    private async Task ShowMyStatistics()
    {
        RequireAccount(); var data = await api.Get("api/me/statistics?dataset=" + DataScope);
        var viewer = new Window { Title = "本人统计", Owner = this, Icon = Icon, Width = 760, Height = 720, MaxHeight = SystemParameters.WorkArea.Height - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new StackPanel { Margin = new Thickness(24) }; panel.Children.Add(Text("本人成果与申请统计", 21, true)); panel.Children.Add(Text(PersonalMetricSummary(data["outcomes"]!), 14)); AddPersonalDistributions(panel, data["outcomes"]!);
        panel.Children.Add(Text($"本人申请状态（共 {data.Number("applicationTotal")} 项）", 15, true));
        foreach (var row in data["applications"]!.Items()) panel.Children.Add(Text($"{Labels.Kind(row.Text("kind"))} · {Labels.State(row.Text("state"))}：{row.Number("count")} 项", 12));
        panel.Children.Add(Text("本人反馈状态", 15, true)); foreach (var row in data["feedback"]!.Items()) panel.Children.Add(Text(FeedbackState(row.Text("state")) + "：" + row.Number("count") + " 项", 12));
        panel.Children.Add(Text(data.Text("notes"), 12)); var close = SecondaryButton("返回"); close.Click += (_, _) => viewer.Close(); panel.Children.Add(close);
        viewer.Content = new ScrollViewer { Content = panel, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; viewer.ShowDialog();
    }
}
