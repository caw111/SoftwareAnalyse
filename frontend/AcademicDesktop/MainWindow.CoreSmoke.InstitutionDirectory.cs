using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyInstitutionDirectory(ApiClient reviewer, string suffix, string output, JsonObject screenshots)
    {
        var originalClient = api; var originalAccount = account?.DeepClone(); int originalPage = Pages.SelectedIndex;
        string prefix = "原生机构目录" + suffix[..8], source = "E03-I-" + suffix + "-00", target = "E03-I-" + suffix + "-01", created = "E03-I-" + suffix + "-20", person = "E03-S-" + suffix + "-00";
        string personName = "原生同名人物" + suffix[..8], registeredField = "原生有来源领域" + suffix[..8], outcomeField = "原生署名成果领域" + suffix[..8];
        for (int index = 0; index < 20; index++)
        {
            string id = "E03-I-" + suffix + "-" + index.ToString("D2"), domain = index < 2 ? "shared-" + suffix + ".example.org" : "institution-" + index + "-" + suffix + ".example.org";
            await reviewer.Post("api/admin/institution-register", new { requestKey = "fixture-institution-" + suffix + "-" + index, id, details = new { name = prefix + index.ToString("D2"), englishName = "Native institution " + index, country = "模拟地区", website = "https://" + domain, emailDomain = domain, rorId = "", reason = "本机合成公开机构夹具，不判定真实组织身份。" }, reason = "仅本机原生机构目录验收夹具", evidenceUrl = "https://example.org/institution-fixture/" + suffix, duplicatesReviewed = true });
        }
        for (int index = 0; index < 21; index++) await reviewer.Post("api/admin/scholars", new { id = "E03-S-" + suffix + "-" + index.ToString("D2"), name = personName, institutionId = index == 0 ? source : target, bio = "合成同名人物；简介不用于推断研究领域。", simulated = true });
        string doi = "10.5555/native-institution-" + suffix;
        var work = new { type = "PAPER", title = "原生机构历史署名" + suffix[..8], date = "2026", doi, abstractText = "保留旧机构原引用，人物登记领域与署名成果主题分别筛选。", venue = "合成机构验收期刊", oaStatus = "UNKNOWN", simulated = true, sourceKey = doi, sourceUrl = "https://example.org/native-institution/" + suffix, contributors = new[] { new { scholarId = person, name = personName, role = "AUTHOR", institutionId = source } }, institutionIds = new[] { source }, fields = new[] { outcomeField }, details = new { } };
        await reviewer.Post("api/admin/imports", new { requestKey = "institution-work-" + suffix, sourceName = "NativeInstitutionDirectory", works = new[] { work } });
        long originalRevision = (await reviewer.Get("api/reference")).Number("revision");
        try
        {
            api = reviewer; account = await reviewer.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(7);
            await CoreInstitutionForm("InstitutionDirectoryCreate", null, (editor, stage) =>
            {
                if (stage != 0) return stage;
                CoreInstitutionField(editor, "新机构独立ID（可留空由系统生成）").Text = created; CoreInstitutionField(editor, "机构名称 *").Text = prefix + "20"; CoreInstitutionField(editor, "英文名称").Text = "Native institution 20"; CoreInstitutionField(editor, "国家 / 地区 *").Text = "模拟地区"; CoreInstitutionField(editor, "官方网站 *").Text = "https://new-" + suffix + ".example.org"; CoreInstitutionField(editor, "官方邮箱域名").Text = "new-" + suffix + ".example.org";
                CoreInstitutionProfileReason(editor); CoreInstitutionSave(editor, "core-institution-register", output, screenshots); return 1;
            });
            AssertSmoke((await api.Get("api/institutions/" + created)).Text("name") == prefix + "20", "原生完整登记没有保存规范机构资料。");
            await CoreInstitutionPaging(prefix, output, screenshots);
            await CoreInstitutionForm("InstitutionDirectoryEdit", source, (editor, stage) =>
            {
                if (stage != 0) return stage; CoreInstitutionField(editor, "机构名称 *").Text = prefix + "更名00"; CoreInstitutionProfileReason(editor); CoreInstitutionSave(editor, "core-institution-edit", output, screenshots); return 1;
            });
            var edited = await api.Get("api/institutions/" + source); AssertSmoke(edited.Text("name") == prefix + "更名00" && edited["aliases"]!.Items().Any(alias => alias.Text("aliasText") == prefix + "00"), "原生编辑未保留原名与别名证据。");
            await CoreInstitutionForm("InstitutionDirectoryEdit", source, (editor, stage) => { if (stage != 0) return stage; CoreInstitutionField(editor, "机构名称 *").Text = "取消编辑不得发布"; CoreInstitutionCapture(editor, "core-institution-edit-cancel", output, screenshots); editor.Close(); return 1; }); AssertSmoke((await api.Get("api/institutions/" + source)).Number("version") == edited.Number("version") && (await api.Get("api/institutions/" + source)).Text("name") == edited.Text("name"), "取消机构编辑意外发布了新资料。");
            await CoreInstitutionState(source, false, output, screenshots);
            AssertSmoke((await api.Get("api/institutions/" + source)).Text("state") == "DISABLED" && (await api.Get("api/institutions?state=active&q=" + source + "&page=0&size=20")).Number("total") == 0, "停用机构仍可作为当前新选择。");
            AssertSmoke((await api.Get("api/scholars?dataset=demo&q=" + person)).Items().Single().Text("institutionState") == "DISABLED" && (await api.Get($"api/institutions/{source}?revision={originalRevision}")).Text("state") == "ACTIVE", "停用机构破坏了既有人员引用或历史状态。");
            await CoreInstitutionState(source, true, output, screenshots); AssertSmoke((await api.Get("api/institutions/" + source)).Text("state") == "ACTIVE", "原生恢复没有允许新的机构选择。");
            await CoreInstitutionForm("InstitutionDirectoryMerge", source, (editor, stage) =>
            {
                var preview = CoreControls<Button>(editor).Single(button => Equals(button.Content, "读取双边当前资料与版本"));
                if (stage == 0) { CoreInstitutionField(editor, "保留目标机构ID *").Text = target; preview.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1; }
                if (stage != 1 || !preview.IsEnabled) return stage;
                AssertSmoke(CoreControls<TextBox>(editor).Single(box => AutomationProperties.GetAutomationId(box) == "InstitutionMergeSource").Text.Contains(source) && CoreControls<TextBox>(editor).Single(box => AutomationProperties.GetAutomationId(box) == "InstitutionMergeTarget").Text.Contains(target), "原生双边比较没有展示两个独立ID。");
                CoreInstitutionField(editor, "确认重复登记的逐项核验理由 *").Text = "本机合成重复登记：逐项核对两个独立ID和公开资料，保留右侧规范目标；共享域名本身不构成归并依据。"; CoreInstitutionField(editor, "重复登记公开证据页面 *").Text = "https://example.org/native-institution-merge"; CoreControls<CheckBox>(editor).Single(check => AutomationProperties.GetName(check) == "明确重复登记确认 *").IsChecked = true; CoreInstitutionSave(editor, "core-institution-merge", output, screenshots); return 2;
            });
            var merged = await api.Get("api/institutions/" + source); AssertSmoke(merged.Flag("merged") && merged.Text("requestedId") == source && merged.Text("canonicalId") == target && merged["rawProfile"]!.Text("state") == "MERGED", "原生归并没有明确保留旧ID与规范去向。");
            AssertSmoke((await api.Get($"api/institutions/{source}?revision={originalRevision}")).Text("canonicalId") == source && (await api.Get("api/admin/institutions/" + source + "/history"))["events"]!.Items().Any(item => item.Text("action") == "MERGE"), "归并覆盖了旧目录或未记录核验历史。");
            await CoreInstitutionOldId(source, target, output, screenshots);
            long beforeFields = (await api.Get("api/reference")).Number("revision");
            await CoreInstitutionForm("InstitutionDirectoryScholarFields", null, (editor, stage) =>
            {
                var load = CoreControls<Button>(editor).Single(button => Equals(button.Content, "读取此独立人物的领域登记"));
                if (stage == 0) { CoreInstitutionField(editor, "独立学者ID *").Text = person; load.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1; }
                if (stage != 1 || !load.IsEnabled) return stage;
                AssertSmoke(CoreInstitutionField(editor, "已读取独立人物与版本").Text.Contains(person), "人物领域登记没有核对独立ID。");
                CoreInstitutionField(editor, "有来源研究领域（每行一个名称）").Text = registeredField; CoreInstitutionField(editor, "研究领域登记来源名称 *").Text = "合成机构公开人员页面"; CoreInstitutionField(editor, "研究领域公开来源页面 *").Text = "https://example.org/native-scholar-fields"; CoreInstitutionField(editor, "研究领域核验理由 *").Text = "原生明确核对独立人物与来源登记，不从简介或成果主题推断研究方向。"; CoreControls<CheckBox>(editor).Single(check => AutomationProperties.GetName(check) == "明确来源登记确认 *").IsChecked = true; CoreInstitutionSave(editor, "core-scholar-fields-register", output, screenshots); return 2;
            });
            var published = await api.Get("api/scholars/" + person + "/fields"); AssertSmoke(published["fields"]!.Items().Single().ToString() == registeredField && published.Text("sourceUrl") == "https://example.org/native-scholar-fields" && (await api.Get($"api/scholars/{person}/fields?revision={beforeFields}"))["fields"]!.AsArray().Count == 0, "原生研究领域登记未保存来源或覆盖旧目录。");
            using var anonymous = new ApiClient(ServerAddress.Text); api = anonymous; account = null; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(1);
            await CoreInstitutionOldId(source, target, output, screenshots);
            ScholarSearch.Text = personName; ScholarDirectoryInstitution.Clear(); ScholarDirectoryField.Clear(); ScholarDirectoryScope.SelectedIndex = 0; ScholarDirectoryDescendants.IsChecked = true; await CoreClick(CoreControls<Button>(this).Single(button => Equals(button.Content, "查找学者")));
            AssertSmoke(scholarDirectoryTotal == 21 && ScholarsGrid.Items.Count == 20 && ScholarsGrid.SelectedItem == null, "同名学者目录未独立分页，或自动选中了一个人物。"); long? pinned = scholarDirectoryRevision; var firstIds = ScholarsGrid.Items.OfType<ScholarVm>().Select(item => item.Id).ToHashSet(); await CoreClick(ScholarsNext); AssertSmoke(scholarDirectoryPage == 1 && scholarDirectoryRevision == pinned && ScholarsGrid.Items.Count == 1 && ScholarsGrid.Items.OfType<ScholarVm>().All(item => !firstIds.Contains(item.Id)), "学者翻页重复条目或丢失固定目录版本。"); CoreInstitutionCapture(this, "core-scholar-directory-pagination", output, screenshots);
            ScholarDirectoryInstitution.Text = target; ScholarDirectoryField.Text = registeredField; await CoreClick(CoreControls<Button>(this).Single(button => Equals(button.Content, "查找学者"))); AssertSmoke(scholarDirectoryTotal == 1 && ScholarsGrid.Items.OfType<ScholarVm>().Single().Id == person, "当前规范机构与有来源登记领域交集筛选错误。");
            ScholarsGrid.SelectedIndex = 0; DateTime detailDeadline = DateTime.UtcNow.AddSeconds(20); while (!ScholarResearchDetails.Text.Contains("https://example.org/native-scholar-fields")) { if (DateTime.UtcNow > detailDeadline) throw new TimeoutException("学者详情未显示登记领域来源。"); await Task.Delay(100); } UpdateLayout(); var identityRow = (DataGridRow)ScholarsGrid.ItemContainerGenerator.ContainerFromIndex(0); var identityText = CoreControls<TextBlock>(identityRow).Single(text => text.Text == person); AssertSmoke(identityRow.ActualHeight >= identityText.DesiredSize.Height, "长独立人物ID在行内被裁切。"); CoreInstitutionCapture(this, "core-scholar-directory-profile-field", output, screenshots); ScholarProfileScroll.ScrollToEnd(); UpdateLayout(); CoreInstitutionCapture(this, "core-scholar-directory-profile-field-bottom", output, screenshots); ScholarProfileScroll.ScrollToTop();
            ScholarDirectoryScope.SelectedIndex = 1; await CoreClick(CoreControls<Button>(this).Single(button => Equals(button.Content, "查找学者"))); AssertSmoke(scholarDirectoryTotal == 0, "有来源登记领域被错误当作署名成果主题。"); ScholarDirectoryField.Text = outcomeField; await CoreClick(CoreControls<Button>(this).Single(button => Equals(button.Content, "查找学者"))); AssertSmoke(scholarDirectoryTotal == 1 && ScholarsGrid.Items.OfType<ScholarVm>().Single().Id == person, "明确署名成果领域范围未找到合成贡献者。"); CoreInstitutionCapture(this, "core-scholar-directory-outcome-field", output, screenshots);
        }
        finally { api = originalClient; account = originalAccount; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); if (CanAccessPage(originalPage)) SwitchPage(originalPage); busy = true; }
    }
    private static TextBox CoreInstitutionField(RequestEditor editor, string name) => CoreControls<TextBox>(editor).Single(box => AutomationProperties.GetName(box) == name);
    private static void CoreInstitutionProfileReason(RequestEditor editor) { CoreInstitutionField(editor, "核验依据与修订理由 *").Text = "原生逐项核对完整资料与独立ID；同名或共享域名不自动判为同一机构。"; CoreInstitutionField(editor, "公开核验证据页面 *").Text = "https://example.org/native-institution-profile"; CoreControls<CheckBox>(editor).Single(check => AutomationProperties.GetName(check) == "明确核查重复候选 *").IsChecked = true; }
    private static void CoreInstitutionCapture(Window window, string picture, string output, JsonObject screenshots) { CoreCapture(window, Path.Combine(Path.GetDirectoryName(output)!, picture + ".png")); screenshots[picture] = picture + ".png"; }
    private static void CoreInstitutionSave(RequestEditor editor, string picture, string output, JsonObject screenshots) { var scroll = (ScrollViewer)editor.Content; scroll.ScrollToTop(); editor.UpdateLayout(); CoreInstitutionCapture(editor, picture + "-top", output, screenshots); scroll.ScrollToEnd(); editor.UpdateLayout(); CoreInstitutionCapture(editor, picture + "-bottom", output, screenshots); CoreControls<Button>(editor).Single(button => AutomationProperties.GetAutomationId(button) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); }
    private static void CoreInstitutionQueue(Window viewer, Button button) => viewer.Dispatcher.BeginInvoke(new Action(() => button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent))));
    private async Task CoreDriveInstitutionDirectory(Func<Window, RequestEditor?, int, int> step)
    {
        Exception? failure = null; int stage = 0; bool visited = false; DateTime deadline = DateTime.UtcNow.AddSeconds(60); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(window => window.IsVisible && window.Title is "机构目录与治理" or "公开机构目录"); if (viewer == null) return; visited = true; var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(window => window.Owner == viewer && window.IsVisible);
            if (failure != null) { editor?.Close(); viewer.Close(); return; }
            try { if (DateTime.UtcNow > deadline) throw new TimeoutException("原生机构目录超时，阶段 " + stage); if (editor != null) { editor.UpdateLayout(); var error = CoreControls<TextBlock>(editor).Single(control => AutomationProperties.GetAutomationId(control) == "RequestError"); if (error.Text.Length > 0) throw new InvalidOperationException(error.Text); } else { if (!((DockPanel)viewer.Content).IsEnabled) return; var status = CoreControls<TextBlock>(viewer).Single(control => AutomationProperties.GetAutomationId(control) == "InstitutionDirectoryStatus"); if (status.Text.Length > 0) throw new InvalidOperationException(status.Text); } viewer.UpdateLayout(); stage = step(viewer, editor, stage); }
            catch (Exception ex) { failure = ex; editor?.Close(); viewer.Close(); }
        };
        timer.Start(); try { await ShowInstitutionDirectory(); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(visited, "机构目录窗口未打开。");
    }
    private async Task CoreInstitutionForm(string action, string? id, Func<RequestEditor, int, int> fill)
    {
        int formStage = 0; bool opened = false;
        await CoreDriveInstitutionDirectory((viewer, editor, stage) =>
        {
            if (editor != null) { opened = true; formStage = fill(editor, formStage); return 2; }
            if (stage == 0 && id != null) { CoreControls<TextBox>(viewer).Single(box => AutomationProperties.GetAutomationId(box) == "InstitutionDirectoryId").Text = id; CoreControls<Button>(viewer).Single(button => AutomationProperties.GetAutomationId(button) == "InstitutionDirectoryOpenId").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1; }
            if (stage < 2) { CoreInstitutionQueue(viewer, CoreControls<Button>(viewer).Single(button => AutomationProperties.GetAutomationId(button) == action)); return 2; }
            if (opened) { viewer.Close(); return 3; } return stage;
        }); AssertSmoke(opened && formStage > 0, "原生机构管理表单未完成：" + action);
    }
    private async Task CoreInstitutionState(string id, bool enable, string output, JsonObject screenshots)
    {
        await CoreInstitutionForm("InstitutionDirectoryToggle", id, (editor, stage) => { if (stage != 0) return stage; AssertSmoke(editor.Title == (enable ? "恢复机构新选择" : "停用机构新选择"), "机构当前状态与原生操作不一致。"); CoreInstitutionField(editor, "状态变更理由 *").Text = "仅原生合成机构，核对证据后" + (enable ? "恢复" : "停用") + "未来新选择，保留既有人员与成果引用。"; CoreInstitutionField(editor, "状态核验证据页面 *").Text = "https://example.org/native-institution-state"; CoreControls<CheckBox>(editor).Single(check => AutomationProperties.GetName(check) == "明确状态变更 *").IsChecked = true; CoreInstitutionSave(editor, enable ? "core-institution-enable" : "core-institution-disable", output, screenshots); return 1; });
    }
    private async Task CoreInstitutionPaging(string prefix, string output, JsonObject screenshots)
    {
        long revision = 0; var first = new HashSet<string>();
        await CoreDriveInstitutionDirectory((viewer, editor, stage) =>
        {
            var rows = CoreControls<ListBox>(viewer).Single(control => AutomationProperties.GetAutomationId(control) == "InstitutionDirectoryRows"); var info = CoreControls<TextBlock>(viewer).Single(control => AutomationProperties.GetAutomationId(control) == "InstitutionDirectoryPage");
            if (stage == 0) { CoreControls<TextBox>(viewer).Single(control => AutomationProperties.GetAutomationId(control) == "InstitutionDirectoryQuery").Text = prefix; CoreControls<Button>(viewer).Single(button => AutomationProperties.GetAutomationId(button) == "InstitutionDirectorySearch").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1; }
            if (stage == 1) { AssertSmoke(rows.Items.Count == 20 && rows.SelectedItem == null && info.Text.Contains("21 家"), "机构目录没有正确分页或自动选中了候选。"); first = rows.Items.OfType<InstitutionDirectoryItem>().Select(item => item.Id).ToHashSet(); revision = long.Parse(info.Text.Split("目录 ")[1]); CoreControls<Button>(viewer).Single(button => AutomationProperties.GetAutomationId(button) == "InstitutionDirectoryNext").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 2; }
            AssertSmoke(rows.Items.Count == 1 && info.Text.Contains("目录 " + revision) && rows.Items.OfType<InstitutionDirectoryItem>().All(item => !first.Contains(item.Id)), "机构目录翻页重复条目或丢失固定版本。"); CoreInstitutionCapture(viewer, "core-institution-directory-pagination", output, screenshots); viewer.Close(); return 3;
        });
    }
    private async Task CoreInstitutionOldId(string source, string target, string output, JsonObject screenshots)
    {
        await CoreDriveInstitutionDirectory((viewer, editor, stage) =>
        {
            if (stage == 0) { CoreControls<TextBox>(viewer).Single(control => AutomationProperties.GetAutomationId(control) == "InstitutionDirectoryId").Text = source; CoreControls<Button>(viewer).Single(button => AutomationProperties.GetAutomationId(button) == "InstitutionDirectoryOpenId").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1; }
            AssertSmoke(CoreControls<TextBlock>(viewer).Any(text => text.Text.Contains("旧ID " + source + " → 规范ID " + target)) && CoreControls<TextBox>(viewer).Single(box => AutomationProperties.GetAutomationId(box) == "InstitutionDirectoryRawProfile").Text.Contains("MERGED"), "原生详情没有显示旧ID去向与原ID状态。"); CoreInstitutionCapture(viewer, "core-institution-directory-old-id", output, screenshots); viewer.Close(); return 2;
        });
    }
}
