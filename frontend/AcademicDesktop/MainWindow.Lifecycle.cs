using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Data;

namespace AcademicDesktop;

public partial class MainWindow
{
    private static string LifecycleLabel(string state) => state switch { "ACTIVE" => "有效", "RETRACTED" => "撤稿 / 失效", "DELETED" => "已软删除", _ => state };
    private async void LifecycleClick(object sender, RoutedEventArgs e) => await Run(ShowLifecycle);
    private async Task ShowLifecycle()
    {
        RequireAccount("ADMIN"); var viewer = new Window { Title = "成果生命周期治理", Owner = this, Icon = Icon, Width = 980, Height = 760, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new Grid { Margin = new Thickness(20) }; foreach (var height in new[] { GridLength.Auto, new GridLength(1, GridUnitType.Star), GridLength.Auto, new GridLength(140), GridLength.Auto }) root.RowDefinitions.Add(new RowDefinition { Height = height });
        var searchPanel = new DockPanel(); root.Children.Add(searchPanel); var search = new TextBox { Text = (AdminWorks.SelectedItem as WorkVm)?.Id ?? "", MaxLength = 500, MinWidth = 160 }; AutomationProperties.SetName(search, "生命周期检索");
        var state = new ComboBox { ItemsSource = new[] { new ReferenceItem("", "全部状态"), new ReferenceItem("ACTIVE", "有效"), new ReferenceItem("RETRACTED", "撤稿 / 失效"), new ReferenceItem("DELETED", "已软删除") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0, Width = 145, Margin = new Thickness(8, 0, 8, 0) }; var find = SecondaryButton("检索"); DockPanel.SetDock(find, Dock.Right); DockPanel.SetDock(state, Dock.Right); searchPanel.Children.Add(find); searchPanel.Children.Add(state); searchPanel.Children.Add(search);
        var rows = new DataGrid { AutoGenerateColumns = false, IsReadOnly = true, Margin = new Thickness(0, 12, 0, 10) }; Grid.SetRow(rows, 1); root.Children.Add(rows);
        foreach (var (title, field, width) in new[] { ("成果名称", "Title", 0), ("状态", "State", 120), ("当前修订", "Revision", 90), ("独立ID", "Id", 270) }) rows.Columns.Add(new DataGridTextColumn { Header = title, Binding = new Binding(field), Width = width == 0 ? new DataGridLength(1, DataGridLengthUnitType.Star) : new DataGridLength(width) });
        var controls = new StackPanel(); Grid.SetRow(controls, 2); root.Children.Add(controls); var paging = new WrapPanel(); var previous = SecondaryButton("上一页"); var next = SecondaryButton("下一页"); var info = new TextBlock { Margin = new Thickness(8) }; paging.Children.Add(previous); paging.Children.Add(next); paging.Children.Add(info); controls.Children.Add(paging);
        controls.Children.Add(Text("治理依据（必填）", 12)); var reason = new TextBox { MaxLength = 2000, Height = 52, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap }; AutomationProperties.SetName(reason, "生命周期治理依据"); controls.Children.Add(reason);
        controls.Children.Add(Text("可核查的证据页面（必填）", 12)); var evidence = new TextBox { MaxLength = 2048 }; AutomationProperties.SetName(evidence, "生命周期证据地址"); controls.Children.Add(evidence);
        var history = new TextBox { IsReadOnly = true, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Margin = new Thickness(0, 10, 0, 10) }; Grid.SetRow(history, 3); root.Children.Add(history);
        var footer = new StackPanel(); Grid.SetRow(footer, 4); root.Children.Add(footer); var actions = new WrapPanel(); footer.Children.Add(actions); var message = new TextBlock { TextWrapping = TextWrapping.Wrap }; footer.Children.Add(message);
        viewer.Content = root; int page = 0; bool running = false; JsonNode? selected = null; var records = new Dictionary<string, JsonNode>(); string? retrySignature = null, retryKey = null;
        async Task FillHistory()
        {
            if (rows.SelectedItem == null) { selected = null; history.Text = "选择一项成果以查看历次治理依据。"; return; }
            string id = (string)rows.SelectedItem.GetType().GetProperty("Id")!.GetValue(rows.SelectedItem)!; selected = records[id]; var changes = await api.Get("api/admin/works/" + id + "/lifecycle");
            history.Text = $"{selected.Text("title")}\n当前：{LifecycleLabel(selected.Text("lifecycleState"))} · 修订 {selected.Number("revision")}\n" + string.Join("\n\n", changes.Items().Select(c => $"{LifecycleLabel(c.Text("beforeState"))} → {LifecycleLabel(c.Text("afterState"))} · 修订 {c.Number("revision")}\n{c.Text("actorName")}：{c.Text("reason")}\n证据：{c.Text("evidenceUrl")}"));
        }
        async Task Refresh()
        {
            string? preserve = selected?.Text("id"); var data = await api.Get($"api/admin/lifecycle?q={Uri.EscapeDataString(search.Text.Trim())}&state={SelectedId(state)}&page={page}&size=20"); records = data["items"]!.Items().ToDictionary(r => r.Text("id"));
            rows.ItemsSource = records.Values.Select(r => new { Id = r.Text("id"), Title = r.Text("title") + (r.Flag("simulated") ? "（模拟）" : ""), State = LifecycleLabel(r.Text("lifecycleState")), Revision = r.Number("revision") }).ToList();
            if (rows.Items.Count > 0) rows.SelectedItem = rows.Items.Cast<object>().FirstOrDefault(r => (string)r.GetType().GetProperty("Id")!.GetValue(r)! == preserve) ?? rows.Items[0];
            long total = data.Number("total"); previous.IsEnabled = page > 0; next.IsEnabled = (page + 1L) * 20 < total && (page + 1L) * 20 <= 10000; info.Text = $"{page + 1} / {Math.Max(1, (total + 19) / 20)} 页 · {total} 项"; await FillHistory();
        }
        async Task Execute(Func<Task> operation) { if (running) return; running = true; root.IsEnabled = false; message.Text = ""; try { await operation(); } catch (Exception ex) { message.Text = ex.Message; } finally { root.IsEnabled = true; running = false; } }
        foreach (var (code, label) in new[] { ("RETRACT", "标记撤稿 / 失效"), ("REINSTATE", "解除撤稿 / 失效"), ("DELETE", "软删除"), ("RESTORE", "恢复") })
        {
            var button = SecondaryButton(label); actions.Children.Add(button); button.Click += async (_, _) => await Execute(async () =>
            {
                if (selected == null || string.IsNullOrWhiteSpace(reason.Text) || string.IsNullOrWhiteSpace(evidence.Text)) throw new InvalidOperationException("请选择成果，并填写治理依据和证据页面。");
                string signature = selected.Text("id") + "|" + selected.Number("revision") + "|" + code + "|" + reason.Text + "|" + evidence.Text;
                if (signature != retrySignature) { retrySignature = signature; retryKey = Guid.NewGuid().ToString("N"); }
                await api.Post("api/admin/works/" + selected.Text("id") + "/lifecycle", new { requestKey = retryKey, baseRevision = selected.Number("revision"), action = code, reason = reason.Text.Trim(), evidenceUrl = evidence.Text.Trim() }); retrySignature = retryKey = null; await Refresh(); message.Text = "已发布新目录版本，旧版本保留；软删除不删除个人说明。";
            });
        }
        var close = SecondaryButton("返回"); close.Click += (_, _) => viewer.Close(); actions.Children.Add(close);
        rows.SelectionChanged += async (_, _) => { if (!running) await Execute(FillHistory); }; find.Click += async (_, _) => await Execute(async () => { page = 0; await Refresh(); }); previous.Click += async (_, _) => await Execute(async () => { page--; await Refresh(); }); next.Click += async (_, _) => await Execute(async () => { page++; await Refresh(); });
        viewer.Closing += (_, e) => { if (running) e.Cancel = true; }; await Execute(Refresh); viewer.ShowDialog(); adminRevision = null; await LoadAdminCatalog();
    }
    private async void InactiveOutcomesClick(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        RequireAccount(); var data = await api.Get("api/me/outcomes/inactive"); var archives = await api.Get("api/me/outcome-archives"); var mergeArchives = await api.Get("api/me/outcome-merge-archives"); var all = data.Items().Concat(archives.Items()).Concat(mergeArchives.Items()).ToList(); var viewer = new Window { Title = "本人失效成果与说明", Owner = this, Icon = Icon, Width = 760, Height = 650, MaxHeight = SystemParameters.WorkArea.Height - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new StackPanel { Margin = new Thickness(24) }; panel.Children.Add(Text("本人失效成果与说明", 20, true)); panel.Children.Add(Text("软删除或门户关联失效后，原有私有标签、说明和顺序仍保留。恢复后有效关联重新展示；本页只读。", 13));
        if (all.Count == 0) panel.Children.Add(Text("暂无失效关联。", 13));
        foreach (var item in all)
        {
            panel.Children.Add(Text(item.Text("title"), 15, true)); panel.Children.Add(Text((item.Text("archiveId") != "" ? "已归档关联" : LifecycleLabel(item.Text("lifecycleState"))) + " · " + item.Text("id") + "\n标签：" + item.Text("personalTags", "无") + "\n顺序：" + item.Number("displayOrder") + "\n个人说明：" + item.Text("personalNote", "无") + (item.Text("archiveId") == "" ? "" : "\n治理原因：" + item.Text("reason") + "\n证据：" + item.Text("evidenceUrl")), 12));
            if (item.Text("targetId") != "") { string target = item.Text("targetId"); var open = SecondaryButton("查看归并后的规范成果"); open.Click += async (_, _) => { open.IsEnabled = false; try { await ShowIndexPublicResult(target, viewer); } catch (Exception ex) { MessageBox.Show(viewer, ex.Message, "无法查看规范成果"); } finally { open.IsEnabled = true; } }; panel.Children.Add(open); }
        }
        var back = SecondaryButton("返回"); back.Click += (_, _) => viewer.Close(); panel.Children.Add(back); viewer.Content = new ScrollViewer { Content = panel, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; viewer.ShowDialog();
    });
}
