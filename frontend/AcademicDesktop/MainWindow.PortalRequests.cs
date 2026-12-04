using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void NewPortalApplication(object sender, RoutedEventArgs e) => await Run(() => ShowPortalEditor());
    private async void InspectPortalApplication(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        if (MyClaims.SelectedItem is not ClaimVm claim || claim.Data.Text("kind") != "PORTAL_NEW") throw new InvalidOperationException("请选择一份新建门户申请。");
        await ShowPortalEditor(claim.Id);
    });
    private async Task ShowPortalEditor(string? id = null)
    {
        RequireAccount("RESEARCHER");
        var claim = id == null ? null : await api.Get("api/claims/" + id);
        bool editable = claim == null || claim.Text("state") is "DRAFT" or "NEED_MORE_INFO";
        var data = claim?["portal"];
        var editor = new RequestEditor(this, "申请新建学者门户", "仅在未找到本人门户时申请。审核员将核对来源、同名候选和机构，明确新建或关联已有学者；通过后不自动确认候选成果。\n" + (claim == null ? "" : Labels.State(claim.Text("state")) + " · " + claim.Text("reason") + "\n门户ID：" + data?.Text("approvedScholarId", "待审核")), editable);
        var name = editor.TextField("姓名 *", data?.Text("name") ?? account!.Text("displayName"), 100, editable);
        var reference = await api.Get("api/reference");
        var choices = reference["institutions"]!.Items().Where(item => item.Text("state", "ACTIVE") == "ACTIVE" && item.Text("canonicalId", item.Text("id")) == item.Text("id")).Select(item => new ReferenceItem(item.Text("id"), item.Text("name"))).ToList();
        string originalInstitution = data?.Text("institutionId") ?? "";
        if (originalInstitution.Length > 0 && choices.All(item => item.Id != originalInstitution)) choices.Add(new ReferenceItem(originalInstitution, originalInstitution + "（原材料机构；已停用或归并，保存须明确改选）"));
        var institution = new ComboBox { ItemsSource = choices, DisplayMemberPath = "Name", SelectedValuePath = "Id", IsEnabled = editable };
        institution.SelectedValue = data?.Text("institutionId") ?? SelectedId(CertificationInstitution);
        if (institution.SelectedIndex < 0 && institution.Items.Count > 0) institution.SelectedIndex = 0;
        editor.AddField("机构 *", institution);
        var bio = editor.TextField("个人简介", data?.Text("bio") ?? "", 2000, editable, true);
        var url = editor.TextField("公开来源页面 *（http:// 或 https://）", data?.Text("sourceUrl") ?? "", 2048, editable);
        var orcid = editor.TextField("ORCID（可选，不代替身份核验）", data?.Text("orcid") ?? account!.Text("orcid"), 80, editable);
        var simulated = new CheckBox { Content = "模拟人物资料", IsChecked = data?.Flag("simulated") ?? DataScope == "demo", IsEnabled = editable };
        editor.AddField("数据类型", simulated);
        var evidence = editor.TextField("身份、机构及新建依据 *", claim?.Text("evidence") ?? "", 8000, editable, true);
        editor.SaveAction = async () =>
        {
            if (SelectedId(institution) == "") throw new InvalidOperationException("请选择已注册机构。");
            var details = new { name = name.Text, institutionId = SelectedId(institution), bio = bio.Text, sourceUrl = url.Text,
                orcid = orcid.Text, simulated = simulated.IsChecked == true, evidence = evidence.Text };
            var saved = id == null ? await api.Post("api/portal-applications", details)
                : await api.Post("api/portal-applications/" + id, new { version = claim!.Number("version"), details });
            id = saved.Text("id");
        };
        if (editor.ShowDialog() != true) return;
        HideCertification(); claimsPage = 0; SwitchPage(6); await LoadMine();
        MyClaims.SelectedItem = MyClaims.Items.OfType<ClaimVm>().FirstOrDefault(item => item.Id == id);
        ShowMessage("新建门户草稿已保存，请在“我的申请”提交审核。");
    }
    private static string PortalSummary(JsonNode data)
    {
        if (data["portal"] is not JsonNode portal) return "";
        return $"\n姓名：{portal.Text("name")}\n机构：{portal.Text("institutionName")}（{portal.Text("institutionId")}）\n简介：{portal.Text("bio")}\n来源：{portal.Text("sourceUrl")}\nORCID：{portal.Text("orcid")}\n模拟：{portal.Flag("simulated")}\n批准门户：{portal.Text("approvedScholarId")}\n候选（不自动关联）：\n"
            + string.Join("\n", portal["candidates"]!.Items().Select(item => $"{item.Text("name")} · {item.Text("id")} · {(item.Flag("claimed") ? "已有管理人" : "未绑定")}")) + "\n";
    }
    private async void ViewClaimHistory(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        var selected = ((Button)sender).Tag?.ToString() == "review" ? ReviewGrid.SelectedItem : MyClaims.SelectedItem;
        if (selected is not ClaimVm claim) throw new InvalidOperationException("请选择申请。");
        var current = await api.Get("api/claims/" + claim.Id);
        var dialog = new Window { Title = "申请材料与历史", Owner = this, Icon = Icon, Width = 760, Height = 680,
            MaxHeight = SystemParameters.WorkArea.Height - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new DockPanel { Margin = new Thickness(20) };
        var buttons = new WrapPanel(); DockPanel.SetDock(buttons, Dock.Top); panel.Children.Add(buttons);
        var previous = new Button { Content = "查看前次申请" }; var original = new Button { Content = "返回当前申请" };
        buttons.Children.Add(previous); buttons.Children.Add(original);
        var text = new TextBox { IsReadOnly = true, TextWrapping = TextWrapping.Wrap, AcceptsReturn = true, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, VerticalContentAlignment = VerticalAlignment.Top };
        panel.Children.Add(text); dialog.Content = panel;
        void Fill()
        {
            previous.IsEnabled = current.Text("predecessorId") != "";
            string events = string.Join("\n", current["events"]!.Items().Select(item => $"版本 {item.Number("version")} · {Labels.State(item.Text("beforeState"))} → {Labels.State(item.Text("afterState"))} · {item.Text("reason")} · 操作者 {item.Text("actorName", "旧记录操作者未知")}（{item.Text("actorId")}） · {DisplayTime(item, "createdAt")}"));
            var labels = new Dictionary<string, string> { ["name"] = "名称", ["institutionId"] = "机构ID", ["englishName"] = "英文名", ["country"] = "国家/地区", ["website"] = "官网", ["emailDomain"] = "邮箱域名", ["rorId"] = "ROR", ["bio"] = "简介", ["sourceUrl"] = "来源", ["orcid"] = "ORCID", ["simulated"] = "模拟资料" };
            string materials = string.Join("\n\n", current["materials"]!.Items().Select(item =>
                $"材料版本 {item.Number("materialVersion")} · {DisplayTime(item, "createdAt")}\n{item.Text("evidence")}\n" + (item["details"] is JsonObject details ? string.Join("\n", details.Where(pair => labels.ContainsKey(pair.Key)).Select(pair => labels[pair.Key] + "：" + pair.Value)) + (details["work"] is JsonNode materialWork ? WorkSummary(materialWork) : "") + (details["scope"] is JsonNode materialScope ? IndexScopeSummary(materialScope) : "") + (details["proposal"] is JsonNode proposal ? MetadataSummary(proposal) : "") : "")));
            text.Text = $"{current.Text("id")}\n{Labels.Kind(current.Text("kind"))} · {Labels.State(current.Text("state"))}\n前次申请：{current.Text("predecessorId", "无")}\n{(current.Flag("legacyMaterialSnapshot") ? "旧申请升级时仅保留已有材料快照；此前遗失的原文无法补回，以下保留可用审计。" : "")}\n状态历史：\n{events}\n\n材料快照：\n{materials}\n\n既有审计记录：\n" + string.Join("\n", current["history"]!.Items().Select(item => $"{Labels.State(item.Text("beforeState"))} → {Labels.State(item.Text("afterState"))} · {item.Text("reason")}"));
        }
        async Task Fetch(string id)
        {
            buttons.IsEnabled = false;
            try { current = await api.Get("api/claims/" + id); Fill(); }
            catch (Exception ex) { text.Text = ex.Message; }
            finally { buttons.IsEnabled = true; }
        }
        previous.Click += async (_, _) => await Fetch(current.Text("predecessorId"));
        original.Click += async (_, _) => await Fetch(claim.Id);
        Fill(); dialog.ShowDialog();
    });
}
