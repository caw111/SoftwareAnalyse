using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void NewInstitutionApplication(object sender, RoutedEventArgs e) => await Run(() => ShowInstitutionEditor());
    private async void EditInstitutionApplication(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        if (MyClaims.SelectedItem is not ClaimVm claim || claim.Data.Text("kind") != "INSTITUTION")
            throw new InvalidOperationException("请选择一份机构申请。");
        await ShowInstitutionEditor(claim.Id);
    });
    private async void RefreshCertificationInstitutions(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        await ReloadCertificationInstitutions();
        if (PortalChoice.Visibility == Visibility.Visible) await LoadCertificationScholars();
    });
    private async Task ReloadCertificationInstitutions()
    {
        string selected = SelectedId(CertificationInstitution);
        var data = await api.Get("api/reference");
        CertificationInstitution.ItemsSource = data["institutions"]!.Items().Where(item => item.Text("state", "ACTIVE") == "ACTIVE" && item.Text("canonicalId", item.Text("id")) == item.Text("id")).Select(item => new ReferenceItem(item.Text("id"), item.Text("name"))).ToList();
        CertificationInstitution.SelectedValue = selected;
        if (CertificationInstitution.SelectedIndex < 0 && CertificationInstitution.Items.Count > 0) CertificationInstitution.SelectedIndex = 0;
    }
    private static string InstitutionSummary(JsonNode data)
    {
        if (data["institution"] is not JsonNode institution) return "";
        string summary = $"\n机构：{institution.Text("name")}\n英文名：{institution.Text("englishName")}\n国家/地区：{institution.Text("country")}\n官网：{institution.Text("website")}\n邮箱域名：{institution.Text("emailDomain")}\nROR：{institution.Text("rorId")}\n通过后的机构ID：{institution.Text("approvedInstitutionId", "尚未生成")}\n";
        if (institution["duplicateCandidates"] is JsonArray candidates && candidates.Count > 0)
            summary += "\n需逐项核查的公开机构候选（同名或共享域名不自动代表同一机构）：\n" + string.Join("\n", candidates.Items().Select(candidate => candidate.Text("name") + "（" + candidate.Text("id") + "）\n公开匹配线索：" + MatchJson(candidate["matchReasons"] ?? candidate["matches"] ?? candidate["reasons"] ?? candidate["signals"]))) + "\n";
        return summary;
    }
    private async Task ShowInstitutionEditor(string? claimId = null)
    {
        RequireAccount();
        if (IsAdmin) throw new InvalidOperationException("管理员请在审核中心处理机构申请。");
        JsonNode? claim = claimId == null ? null : await api.Get("api/claims/" + claimId);
        bool editable = claim == null || claim.Text("state") is "DRAFT" or "NEED_MORE_INFO";
        var details = claim?["institution"];
        var dialog = new Window { Title = claimId == null ? "申请注册机构" : editable ? "修改机构申请资料" : "查看机构申请资料", Icon = Icon, Owner = this,
            Width = 580, Height = 740, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40,
            WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new StackPanel { Margin = new Thickness(24) };
        panel.Children.Add(Text(claim == null ? "机构不存在时，可先申请注册，无需提前取得科研身份。保存后到“我的申请”提交审核。"
            : $"{Labels.State(claim.Text("state"))} · {claim.Text("reason")}\n登记机构ID：{details?.Text("approvedInstitutionId", "尚未生成")}\n仅草稿或待补充时可修改资料。", 13));
        TextBox Field(string title, string value, int length, bool multiline = false)
        {
            panel.Children.Add(Text(title, 12));
            var field = new TextBox { Text = value, MaxLength = length, Margin = new Thickness(0, 0, 0, 10),
                Height = multiline ? 90 : 36, AcceptsReturn = multiline, TextWrapping = TextWrapping.Wrap, IsReadOnly = !editable,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            panel.Children.Add(field); return field;
        }
        var name = Field("机构名称 *", details?.Text("name") ?? "", 200);
        var englishName = Field("英文名称（可选）", details?.Text("englishName") ?? "", 200);
        var country = Field("国家 / 地区 *", details?.Text("country") ?? "", 100);
        var website = Field("官方网站 *（http:// 或 https://）", details?.Text("website") ?? "", 2048);
        var emailDomain = Field("官方邮箱域名（可选，例如 example.edu.cn）", details?.Text("emailDomain") ?? "", 253);
        var rorId = Field("ROR ID 或 ror.org 地址（可选）", details?.Text("rorId") ?? "", 80);
        var reason = Field("申请理由 / 核验依据 *", claim?.Text("evidence") ?? "", 8000, true);
        var error = Text("", 12, false, "#A54B35"); panel.Children.Add(error);
        var buttons = new WrapPanel();
        var save = new Button { Content = "保存草稿 / 补充资料", Visibility = editable ? Visibility.Visible : Visibility.Collapsed };
        var cancel = SecondaryButton("取消"); cancel.IsCancel = true;
        cancel.Click += (_, _) => dialog.Close();
        buttons.Children.Add(save); buttons.Children.Add(cancel); panel.Children.Add(buttons);
        bool saving = false;
        dialog.Closing += (_, e) => { if (saving) e.Cancel = true; };
        save.Click += async (_, _) =>
        {
            if (saving || !editable) return;
            saving = true; panel.IsEnabled = false; error.Text = "";
            try
            {
                var input = new { name = name.Text, englishName = englishName.Text, country = country.Text,
                    website = website.Text, emailDomain = emailDomain.Text, rorId = rorId.Text, reason = reason.Text };
                var updated = claimId == null ? await api.Post("api/institution-applications", input)
                    : await api.Post("api/institution-applications/" + claimId, new { version = claim!.Number("version"), details = input });
                claimId = updated.Text("id"); saving = false; dialog.DialogResult = true;
            }
            catch (Exception ex) { error.Text = ex.Message; }
            finally { saving = false; panel.IsEnabled = true; }
        };
        dialog.Content = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = panel };
        dialog.Loaded += (_, _) => name.Focus();
        if (dialog.ShowDialog() != true) return;
        HideCertification(); claimsPage = 0; SwitchPage(6); await LoadMine();
        MyClaims.SelectedItem = MyClaims.Items.OfType<ClaimVm>().FirstOrDefault(item => item.Id == claimId);
        ShowMessage("机构资料已保存，请在“我的申请”点击“提交草稿 / 补充重提”。");
    }
}
