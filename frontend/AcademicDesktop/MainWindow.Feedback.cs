using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Data;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void OpenFeedback(object sender, RoutedEventArgs e) => await Run(ShowFeedbackHub);
    private static string FeedbackState(string state) => state switch { "PENDING" => "待受理", "UNDER_REVIEW" => "审核中", "NEED_MORE_INFO" => "待补充", "RESOLVED" => "已处理", "REJECTED" => "已驳回", _ => state };
    private async Task ShowFeedbackForm(string kind = "WORK", string id = "")
    {
        var form = new RequestEditor(this, "公共数据反馈", "可反馈成果或门户资料问题。反馈不授予公共修改权限；匿名提交须完成校验，并自行保存受理编号和查询凭据。", true, "提交反馈");
        var target = new ComboBox { ItemsSource = new[] { new ReferenceItem("WORK", "成果"), new ReferenceItem("PORTAL", "学者门户") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedValue = kind }; form.AddField("反馈对象", target);
        var targetId = form.TextField("成果或学者门户ID *", id, 80, true);
        var issue = new ComboBox { ItemsSource = new[] { new ReferenceItem("METADATA", "资料错误"), new ReferenceItem("IDENTITY", "人物/身份关联问题"), new ReferenceItem("DUPLICATE", "疑似重复"), new ReferenceItem("BROKEN_LINK", "链接失效"), new ReferenceItem("OTHER", "其他") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedValue = "METADATA" }; form.AddField("问题类型", issue);
        var description = form.TextField("问题描述与证据 *", "", 4000, true, true);
        var url = form.TextField("可核查的证据页面 *（http:// 或 https://）", "", 2048, true);
        JsonNode? challenge = account == null ? await api.Get("api/feedback/challenge") : null;
        TextBox? answer = challenge == null ? null : form.TextField("匿名校验：" + challenge.Text("question"), "", 10, true);
        JsonNode? receipt = null;
        form.SaveAction = async () => { receipt = await api.Post("api/feedback", new { targetKind = SelectedId(target), targetId = targetId.Text.Trim(), issueType = SelectedId(issue), description = description.Text, evidenceUrl = url.Text.Trim(), challengeId = challenge?.Text("id"), answer = answer?.Text }); };
        if (form.ShowDialog() != true || receipt == null) return;
        var viewer = new RequestEditor(this, "反馈已受理", "受理后需管理员核验。以下查询凭据仅本次显示；匿名用户请保存，凭据持有人可查询该条反馈。", false);
        viewer.TextField("受理编号", receipt.Text("id"), 36, false); viewer.TextField("查询凭据", receipt.Text("receipt"), 64, false);
        var copy = SecondaryButton("复制编号和查询凭据"); copy.Click += (_, _) => Clipboard.SetText(receipt.Text("id") + "\n" + receipt.Text("receipt")); viewer.AddField("保存查询信息", copy); viewer.ShowDialog();
    }
    private async Task ShowFeedbackHub()
    {
        var viewer = new Window { Title = IsAdmin ? "公众反馈审核" : "我的反馈与受理查询", Owner = this, Icon = Icon, Width = 900, Height = 720, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new Grid { Margin = new Thickness(20) }; root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); root.RowDefinitions.Add(new RowDefinition()); root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var toolbar = new WrapPanel(); root.Children.Add(toolbar);
        var create = new Button { Content = "提交数据反馈", Visibility = IsAdmin ? Visibility.Collapsed : Visibility.Visible }; var refresh = SecondaryButton("刷新列表"); toolbar.Children.Add(create); toolbar.Children.Add(refresh);
        var previous = SecondaryButton("上一页"); var next = SecondaryButton("下一页"); var pageInfo = Text("", 12); toolbar.Children.Add(previous); toolbar.Children.Add(pageInfo); toolbar.Children.Add(next);
        var body = new Grid(); body.RowDefinitions.Add(new RowDefinition()); body.RowDefinitions.Add(new RowDefinition()); Grid.SetRow(body, 1); root.Children.Add(body);
        var rows = new DataGrid { Margin = new Thickness(0, 8, 0, 8) };
        rows.Columns.Add(new DataGridTextColumn { Header = "受理编号", Binding = new Binding("Id"), Width = 285 }); rows.Columns.Add(new DataGridTextColumn { Header = "目标", Binding = new Binding("Target"), Width = new DataGridLength(1, DataGridLengthUnitType.Star) }); rows.Columns.Add(new DataGridTextColumn { Header = "状态", Binding = new Binding("State"), Width = 90 }); body.Children.Add(rows);
        var detail = new TextBox { IsReadOnly = true, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, VerticalContentAlignment = VerticalAlignment.Top, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; Grid.SetRow(detail, 1); body.Children.Add(detail);
        var bottom = new StackPanel { Margin = new Thickness(0, 10, 0, 0) }; Grid.SetRow(bottom, 2); root.Children.Add(bottom);
        var lookup = new WrapPanel { Visibility = IsAdmin ? Visibility.Collapsed : Visibility.Visible }; var lookupLabel = Text("受理编号 / 查询凭据：匿名用户填写保存的信息；登录用户也可选择本人列表记录。", 12); lookupLabel.Visibility = lookup.Visibility; bottom.Children.Add(lookupLabel); bottom.Children.Add(lookup);
        var id = new TextBox { Width = 300, MaxLength = 36, ToolTip = "受理编号" }; var receipt = new PasswordBox { Width = 260, MaxLength = 64, ToolTip = "查询凭据" }; var find = new Button { Content = "凭据查询" }; lookup.Children.Add(id); lookup.Children.Add(receipt); lookup.Children.Add(find);
        var controls = new WrapPanel { Margin = new Thickness(0, 8, 0, 0), Visibility = IsAdmin ? Visibility.Visible : Visibility.Collapsed };
        var reasonLabel = Text("处理依据（终审或要求补充时必填）", 12); reasonLabel.Visibility = controls.Visibility; bottom.Children.Add(reasonLabel);
        var reason = new TextBox { Height = 48, MaxLength = 2000, TextWrapping = TextWrapping.Wrap, ToolTip = "处理依据", Visibility = controls.Visibility }; bottom.Children.Add(reason);
        var changeLabel = Text("相关公开修订编号（可空，必须属于此反馈成果）", 12); changeLabel.Visibility = controls.Visibility; bottom.Children.Add(changeLabel);
        var change = new TextBox { Width = 280, MaxLength = 36, ToolTip = "相关公开修订编号（可空）", HorizontalAlignment = HorizontalAlignment.Left, Visibility = IsAdmin ? Visibility.Visible : Visibility.Collapsed }; bottom.Children.Add(change);
        bottom.Children.Add(controls);
        var supplement = SecondaryButton("补充反馈材料"); bottom.Children.Add(supplement);
        var message = Text("", 12, false, "#A54B35"); bottom.Children.Add(message); viewer.Content = root;
        JsonNode? selected = null; int page = 0; bool running = false, newAfterClose = false;
        void Fill(JsonNode data)
        {
            selected = data; id.Text = data.Text("id");
            detail.Text = $"{FeedbackState(data.Text("state"))} · 版本 {data.Number("version")}\n目标：{(data.Text("targetKind") == "WORK" ? "成果" : "学者门户")} / {data.Text("targetId")}\n{data.Text("description")}\n证据：{data.Text("evidenceUrl")}\n处理意见：{data.Text("reason")}\n相关修订：{data.Text("relatedChangeId")}\n\n历次材料：\n" + string.Join("\n\n", data["materials"]!.Items().Select(item => $"版本 {item.Number("version")} · {DisplayTime(item, "createdAt")}\n{item.Text("description")}\n{item.Text("evidenceUrl")}")) + "\n\n状态历史：\n" + string.Join("\n", data["history"]!.Items().Select(item => $"{FeedbackState(item.Text("beforeState"))} → {FeedbackState(item.Text("afterState"))} · {item.Text("reason")} · {item.Text("actorName", "匿名提交或旧记录")}"));
            supplement.Visibility = !IsAdmin && data.Text("state") == "NEED_MORE_INFO" ? Visibility.Visible : Visibility.Collapsed;
        }
        async Task Refresh()
        {
            if (account == null) { pageInfo.Text = "匿名用户使用凭据查询"; previous.IsEnabled = next.IsEnabled = false; return; }
            var data = await api.Get($"api/{(IsAdmin ? "admin/feedback" : "me/feedback")}?page={page}&size=20");
            rows.ItemsSource = data["items"]!.Items().Select(item => new { Id = item.Text("id"), Target = item.Text("targetId"), State = FeedbackState(item.Text("state")) }).ToList();
            long total = data.Number("total"); previous.IsEnabled = page > 0; next.IsEnabled = (page + 1L) * 20 < total; pageInfo.Text = $"{page + 1} / {Math.Max(1, (total + 19) / 20)} 页 · {total}条";
        }
        async Task Execute(Func<Task> operation) { if (running) return; running = true; root.IsEnabled = false; message.Text = ""; try { await operation(); } catch (Exception ex) { message.Text = ex.Message; } finally { running = false; root.IsEnabled = true; } }
        rows.SelectionChanged += async (_, _) => { if (running || rows.SelectedItem == null) return; string value = (string)rows.SelectedItem.GetType().GetProperty("Id")!.GetValue(rows.SelectedItem)!; await Execute(async () => Fill(await api.Get("api/feedback/" + value))); };
        find.Click += async (_, _) => await Execute(async () => Fill(await api.Post("api/feedback/" + id.Text.Trim() + "/status", new { receipt = receipt.Password })));
        create.Click += (_, _) => { newAfterClose = true; viewer.Close(); };
        refresh.Click += async (_, _) => await Execute(Refresh); previous.Click += async (_, _) => await Execute(async () => { page = Math.Max(0, page - 1); await Refresh(); }); next.Click += async (_, _) => await Execute(async () => { page++; await Refresh(); });
        foreach (var action in new[] { ("TAKE", "领取"), ("RESOLVE", "已处理"), ("NEED_MORE_INFO", "待补充"), ("REJECT", "驳回"), ("RELEASE", "释放占用") })
        {
            var button = SecondaryButton(action.Item2); controls.Children.Add(button); button.Click += async (_, _) => await Execute(async () =>
            { if (selected == null) throw new InvalidOperationException("请选择反馈。"); Fill(await api.Post("api/admin/feedback/" + selected.Text("id"), new { version = selected.Number("version"), action = action.Item1, reason = reason.Text, relatedChangeId = change.Text.Trim() })); await Refresh(); });
        }
        supplement.Click += async (_, _) => await Execute(async () =>
        {
            if (selected == null) throw new InvalidOperationException("请选择待补充反馈。"); var form = new RequestEditor(viewer, "补充反馈资料", "补充后重新进入待受理，原始材料继续保留。", true);
            var text = form.TextField("补充后的描述与证据 *", selected.Text("description"), 4000, true, true); var url = form.TextField("核验网址 *", selected.Text("evidenceUrl"), 2048, true);
            form.SaveAction = async () => Fill(await api.Post("api/feedback/" + selected.Text("id") + "/supplement", new { version = selected.Number("version"), receipt = receipt.Password, description = text.Text, evidenceUrl = url.Text })); form.ShowDialog(); await Refresh();
        });
        await Refresh(); viewer.Closing += (_, args) => { if (running) args.Cancel = true; }; viewer.ShowDialog(); if (newAfterClose) await ShowFeedbackForm();
    }
}
