using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private sealed record InstitutionDirectoryItem(JsonNode Data)
    {
        public string Id => Data.Text("id", Data.Text("institutionId"));
        public override string ToString() => Data.Text("name") + " · " + Id + "\n" + InstitutionStateLabel(Data.Text("state")) + (Data.Text("canonicalId") is { Length: > 0 } target && target != Id ? " → " + target : "");
    }
    private static string InstitutionStateLabel(string state) => state switch { "DISABLED" => "已停用", "MERGED" => "已归并", _ => "可用于新选择" };
    private static string InstitutionProfileText(JsonNode data)
    {
        string id = data.Text("id", data.Text("institutionId"));
        return $"{data.Text("name")} · 独立ID {id}\n状态：{InstitutionStateLabel(data.Text("state"))} · 版本 {data.Number("version")}\n英文名：{data.Text("englishName", "未提供")}\n国家/地区：{data.Text("country", "未提供")}\n官网：{data.Text("website", "未提供")}\n邮箱域：{data.Text("emailDomain", "未提供")}\nROR：{data.Text("rorId", "未提供")}";
    }
    private async void OpenInstitutionDirectory(object sender, RoutedEventArgs e) => await Run(ShowInstitutionDirectory);
    private async Task ShowInstitutionDirectory()
    {
        var viewer = new Window { Owner = this, Icon = Icon, Style = (Style)FindResource(typeof(Window)), Title = IsAdmin ? "机构目录与治理" : "公开机构目录", Width = 1040, Height = 760, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var root = new DockPanel { Margin = new Thickness(20) }; viewer.Content = root;
        var top = new StackPanel(); DockPanel.SetDock(top, Dock.Top); root.Children.Add(top);
        top.Children.Add(Text("机构ID独立区分。同名、共享域名只供核查，不自动归并。停用只阻止新的选择，不撤销既有认证或历史署名。", 12));
        var filters = new WrapPanel(); top.Children.Add(filters);
        var query = new TextBox { Width = 260, MaxLength = 200 }; AutomationProperties.SetAutomationId(query, "InstitutionDirectoryQuery"); filters.Children.Add(query);
        var state = new ComboBox { Width = 130, ItemsSource = new[] { new ReferenceItem("all", "全部状态"), new ReferenceItem("active", "可用机构"), new ReferenceItem("disabled", "已停用") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0 }; AutomationProperties.SetAutomationId(state, "InstitutionDirectoryState"); filters.Children.Add(state);
        var search = new Button { Content = "查找机构" }; AutomationProperties.SetAutomationId(search, "InstitutionDirectorySearch"); filters.Children.Add(search);
        var idLine = new WrapPanel(); top.Children.Add(idLine); var directId = new TextBox { Width = 260, MaxLength = 80, ToolTip = "按独立ID打开；支持旧ID查看规范去向" }; AutomationProperties.SetAutomationId(directId, "InstitutionDirectoryId"); idLine.Children.Add(directId);
        var openId = new Button { Content = "按机构ID查看（含旧ID）" }; AutomationProperties.SetAutomationId(openId, "InstitutionDirectoryOpenId"); idLine.Children.Add(openId);
        var footer = new StackPanel { Margin = new Thickness(0, 10, 0, 0) }; DockPanel.SetDock(footer, Dock.Bottom); root.Children.Add(footer);
        var paging = new WrapPanel(); footer.Children.Add(paging); var previous = SecondaryButton("机构上一页"); var next = SecondaryButton("机构下一页"); var pageInfo = Text("", 12); paging.Children.Add(previous); paging.Children.Add(pageInfo); paging.Children.Add(next); AutomationProperties.SetAutomationId(previous, "InstitutionDirectoryPrevious"); AutomationProperties.SetAutomationId(next, "InstitutionDirectoryNext"); AutomationProperties.SetAutomationId(pageInfo, "InstitutionDirectoryPage");
        var actions = new WrapPanel(); footer.Children.Add(actions);
        Button Action(string label, string id) { var button = SecondaryButton(label); AutomationProperties.SetAutomationId(button, id); actions.Children.Add(button); return button; }
        var browse = Action("浏览此机构的学者", "InstitutionDirectoryScholars"); browse.Visibility = IsAdmin ? Visibility.Collapsed : Visibility.Visible;
        var create = Action("登记新机构", "InstitutionDirectoryCreate"); var edit = Action("编辑规范资料", "InstitutionDirectoryEdit"); var toggle = Action("停用 / 恢复新选择", "InstitutionDirectoryToggle"); var merge = Action("比较并归并重复机构", "InstitutionDirectoryMerge"); var history = Action("变更与归并历史", "InstitutionDirectoryHistory"); var fields = Action("登记人物研究领域", "InstitutionDirectoryScholarFields");
        foreach (var button in new[] { create, edit, toggle, merge, history, fields }) button.Visibility = IsAdmin ? Visibility.Visible : Visibility.Collapsed;
        var status = Text("", 12, false, "#80591B"); AutomationProperties.SetAutomationId(status, "InstitutionDirectoryStatus"); footer.Children.Add(status);
        var grid = new Grid(); grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(330) }); grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(16) }); grid.ColumnDefinitions.Add(new ColumnDefinition()); root.Children.Add(grid);
        var rows = new ListBox(); AutomationProperties.SetAutomationId(rows, "InstitutionDirectoryRows"); grid.Children.Add(rows);
        var detail = new StackPanel { Margin = new Thickness(10) }; detail.Children.Add(Text("请选择具体机构，或按独立ID查看旧ID去向。", 13)); var detailScroll = new ScrollViewer { Content = detail, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; Grid.SetColumn(detailScroll, 2); grid.Children.Add(detailScroll);
        int selectedPage = 0; long totalInstitutions = 0; long? selectedRevision = null; JsonNode? selectedProfile = null; bool running = false; string loadedQuery = "", loadedState = "all"; string? navigateInstitution = null;
        async Task ShowProfile(string id, long? revision)
        {
            var profile = await api.Get("api/institutions/" + Uri.EscapeDataString(id) + (revision.HasValue ? "?revision=" + revision : "")); selectedProfile = profile;
            detail.Children.Clear(); detail.Children.Add(Text(InstitutionProfileText(profile), 14, true));
            string requested = profile.Text("requestedId", id), canonical = profile.Text("canonicalId", profile.Text("id", id));
            detail.Children.Add(Text(profile.Flag("merged") || requested != canonical ? $"旧ID {requested} → 规范ID {canonical}。原引用与历史记录保留，不假定旧版资料已变成当前资料。" : "规范机构ID：" + canonical, 12));
            if (profile.Flag("legacySnapshot") || profile["rawProfile"]?.Flag("legacySnapshot") == true) detail.Children.Add(Text("早期资料没有完整历史快照。此处 legacySnapshot 仅为可取得的基线，不能视为已还原当时完整资料。", 12, true, "#80591B"));
            detail.Children.Add(Text("来源别名与证据（名称相同不代表同一机构）", 12, true));
            var aliases = new TextBox { Text = MatchJson(profile["aliases"]), IsReadOnly = true, TextWrapping = TextWrapping.Wrap, Height = 120, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; AutomationProperties.SetAutomationId(aliases, "InstitutionDirectoryAliases"); detail.Children.Add(aliases);
            if (profile["rawProfile"] != null && (profile.Flag("merged") || requested != canonical)) { detail.Children.Add(Text("请求的原ID资料", 12, true)); var raw = new TextBox { Text = MatchJson(profile["rawProfile"]), IsReadOnly = true, TextWrapping = TextWrapping.Wrap, Height = 160, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; AutomationProperties.SetAutomationId(raw, "InstitutionDirectoryRawProfile"); detail.Children.Add(raw); }
            detailScroll.ScrollToTop();
        }
        async Task Load(bool reset, int? requested = null)
        {
            int nextPage = reset ? 0 : requested ?? selectedPage; string nextQuery = reset ? query.Text.Trim() : loadedQuery, nextState = reset ? SelectedId(state) : loadedState;
            var response = await api.Get($"api/institutions?q={Uri.EscapeDataString(nextQuery)}&state={nextState}&page={nextPage}&size=20" + (!reset && selectedRevision.HasValue ? "&revision=" + selectedRevision : ""));
            selectedPage = nextPage; selectedRevision = response.Number("revision"); totalInstitutions = response.Number("total"); loadedQuery = nextQuery; loadedState = nextState;
            rows.ItemsSource = response["items"]!.Items().Select(item => new InstitutionDirectoryItem(item)).ToList(); rows.SelectedIndex = -1; selectedProfile = null; detail.Children.Clear(); detail.Children.Add(Text("请选择独立机构ID查看资料；同名条目不会自动关联。", 13));
            pageInfo.Text = $"{selectedPage + 1} / {Math.Max(1, (totalInstitutions + 19) / 20)} 页 · {totalInstitutions} 家 · 每页20家 · 目录 {selectedRevision}"; previous.IsEnabled = selectedPage > 0; next.IsEnabled = (selectedPage + 1L) * 20 < totalInstitutions && (selectedPage + 1L) * 20 < 10000;
        }
        async Task Execute(Func<Task> operation)
        {
            if (running) return; running = true; root.IsEnabled = false; status.Text = "";
            try { await operation(); } catch (Exception ex) { status.Text = ex.Message; } finally { running = false; root.IsEnabled = true; }
        }
        string SelectionId() => selectedProfile?.Text("canonicalId", selectedProfile.Text("id")) is { Length: > 0 } selected ? selected : throw new InvalidOperationException("请先选择具体机构。");
        async Task ReloadAfter(string? selected) { await Load(true); if (!string.IsNullOrWhiteSpace(selected)) await ShowProfile(selected, selectedRevision); }
        search.Click += async (_, _) => await Execute(() => Load(true)); previous.Click += async (_, _) => await Execute(() => query.Text.Trim() != loadedQuery || SelectedId(state) != loadedState ? Load(true) : Load(false, selectedPage - 1)); next.Click += async (_, _) => await Execute(() => query.Text.Trim() != loadedQuery || SelectedId(state) != loadedState ? Load(true) : Load(false, selectedPage + 1));
        rows.SelectionChanged += async (_, _) => { if (!running && rows.SelectedItem is InstitutionDirectoryItem item) await Execute(() => ShowProfile(item.Id, selectedRevision)); };
        openId.Click += async (_, _) => await Execute(async () => { if (directId.Text.Trim().Length == 0) throw new InvalidOperationException("请输入独立机构ID。"); await ShowProfile(directId.Text.Trim(), selectedRevision); });
        browse.Click += (_, _) => { if (selectedProfile == null) { status.Text = "请先选择具体机构。"; return; } navigateInstitution = SelectionId(); viewer.Close(); };
        create.Click += async (_, _) => await Execute(async () => { string? id = await EditInstitutionProfile(viewer, null); if (id != null) await ReloadAfter(id); });
        edit.Click += async (_, _) => await Execute(async () => { string? id = await EditInstitutionProfile(viewer, SelectionId()); if (id != null) await ReloadAfter(id); });
        toggle.Click += async (_, _) => await Execute(async () => { string? id = await ChangeInstitutionState(viewer, SelectionId()); if (id != null) await ReloadAfter(id); });
        merge.Click += async (_, _) => await Execute(async () => { string? id = await MergeInstitutionProfiles(viewer, selectedProfile == null ? "" : SelectionId()); if (id != null) await ReloadAfter(id); });
        history.Click += async (_, _) => await Execute(async () => { if (selectedProfile == null) throw new InvalidOperationException("请先选择具体机构。"); string id = selectedProfile.Text("requestedId", selectedProfile.Text("id")); var data = await api.Get("api/admin/institutions/" + Uri.EscapeDataString(id) + "/history"); var editor = new RequestEditor(viewer, "机构变更与归并历史 · " + id, "完整保留此请求ID的版本与操作依据。早期 legacySnapshot 只作基线，不宣称存在精确旧资料。", false); editor.TextField("历史材料与来源", MatchJson(data), 1000000, false, true).Height = 430; editor.ShowDialog(); });
        fields.Click += async (_, _) => await Execute(() => EditScholarResearchFields(viewer));
        viewer.Closing += (_, e) => { if (running) e.Cancel = true; }; await Load(true); viewer.ShowDialog();
        if (navigateInstitution != null) { ScholarSearch.Clear(); ScholarDirectoryField.Clear(); ScholarDirectoryInstitution.Text = navigateInstitution; SwitchPage(1); await LoadScholarDirectory(true); }
    }
    private async Task<string?> EditInstitutionProfile(Window owner, string? id)
    {
        RequireAccount("ADMIN"); JsonNode? profile = id == null ? null : await api.Get("api/institutions/" + Uri.EscapeDataString(id));
        var editor = new RequestEditor(owner, id == null ? "登记规范机构" : "编辑规范机构资料", "只修改当前规范机构资料，新版保留原姓名别名和历史。重名与共享域名须人工核查，不据此自动归并。" + (profile == null ? "" : "\n" + InstitutionProfileText(profile)), true, id == null ? "明确登记新机构" : "明确发布机构修订") { Width = 760 };
        var institutionId = editor.TextField("新机构独立ID（可留空由系统生成）", id ?? "", 80, id == null);
        var name = editor.TextField("机构名称 *", profile?.Text("name") ?? "", 200, true); var english = editor.TextField("英文名称", profile?.Text("englishName") ?? "", 200, true); var country = editor.TextField("国家 / 地区 *", profile?.Text("country") ?? "", 100, true); var website = editor.TextField("官方网站 *", profile?.Text("website") ?? "", 2048, true); var email = editor.TextField("官方邮箱域名", profile?.Text("emailDomain") ?? "", 253, true); var ror = editor.TextField("ROR ID 或 ror.org 地址", profile?.Text("rorId") ?? "", 80, true);
        var reason = editor.TextField("核验依据与修订理由 *", "", 2000, true, true); var evidence = editor.TextField("公开核验证据页面 *", "", 2048, true); var reviewed = new CheckBox { Content = "已逐项核查同名、共享域名与ROR候选；此操作不自动判定重复机构" }; editor.AddField("明确核查重复候选 *", reviewed);
        string requestKey = "institution-ui-" + Guid.NewGuid().ToString("N"); JsonNode? updated = null;
        editor.SaveAction = async () =>
        {
            if (reviewed.IsChecked != true) throw new InvalidOperationException("请先明确核查可能的重复候选。");
            var details = new { name = name.Text.Trim(), englishName = english.Text.Trim(), country = country.Text.Trim(), website = website.Text.Trim(), emailDomain = email.Text.Trim(), rorId = ror.Text.Trim(), reason = reason.Text.Trim() };
            updated = id == null ? await api.Post("api/admin/institution-register", new { requestKey, id = institutionId.Text.Trim().Length > 0 ? institutionId.Text.Trim() : null, details, reason = reason.Text.Trim(), evidenceUrl = evidence.Text.Trim(), duplicatesReviewed = true }) : await api.Post("api/admin/institutions/" + Uri.EscapeDataString(id) + "/edit", new { requestKey, version = profile!.Number("version"), details, reason = reason.Text.Trim(), evidenceUrl = evidence.Text.Trim(), duplicatesReviewed = true });
        };
        return editor.ShowDialog() == true && updated != null ? updated.Text("canonicalId", updated.Text("id", id ?? "")) : null;
    }
    private async Task<string?> ChangeInstitutionState(Window owner, string id)
    {
        RequireAccount("ADMIN"); var profile = await api.Get("api/institutions/" + Uri.EscapeDataString(id)); bool enable = profile.Text("state") == "DISABLED";
        var editor = new RequestEditor(owner, enable ? "恢复机构新选择" : "停用机构新选择", InstitutionProfileText(profile) + "\n此操作只影响今后的候选选择；不会撤销既有门户权限、确认成果或历史署名。归并旧ID不能以恢复操作假造为独立机构。", true, enable ? "明确恢复新选择" : "明确停用新选择");
        var reason = editor.TextField("状态变更理由 *", "", 2000, true, true); var evidence = editor.TextField("状态核验证据页面 *", "", 2048, true); var confirm = new CheckBox { Content = "确认仅改变今后新选择，不撤销既有权限与历史记录" }; editor.AddField("明确状态变更 *", confirm);
        string requestKey = "institution-state-ui-" + Guid.NewGuid().ToString("N"); bool saved = false;
        editor.SaveAction = async () => { if (confirm.IsChecked != true) throw new InvalidOperationException("请明确确认状态变更范围。"); await api.Post("api/admin/institutions/" + Uri.EscapeDataString(id) + "/state", new { requestKey, version = profile.Number("version"), enabled = enable, reason = reason.Text.Trim(), evidenceUrl = evidence.Text.Trim() }); saved = true; };
        return editor.ShowDialog() == true && saved ? id : null;
    }
    private Task<string?> MergeInstitutionProfiles(Window owner, string sourceId)
    {
        RequireAccount("ADMIN");
        var editor = new RequestEditor(owner, "核对并归并重复机构", "明确指定来源ID与保留目标。必须先读取双边当前资料，核对版本与证据，再确认确为重复登记。目标资料保留，原引用及旧历史不改写；共享域名不构成自动归并依据。", true, "明确归并到保留目标") { Width = 920 };
        var source = editor.TextField("来源机构ID *", sourceId, 80, true); var target = editor.TextField("保留目标机构ID *", "", 80, true); var previewButton = new Button { Content = "读取双边当前资料与版本" }; editor.AddField("双边比较", previewButton);
        var compare = new Grid(); compare.ColumnDefinitions.Add(new ColumnDefinition()); compare.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(12) }); compare.ColumnDefinitions.Add(new ColumnDefinition());
        var left = new TextBox { IsReadOnly = true, TextWrapping = TextWrapping.Wrap, Height = 190, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; var right = new TextBox { IsReadOnly = true, TextWrapping = TextWrapping.Wrap, Height = 190, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; AutomationProperties.SetAutomationId(left, "InstitutionMergeSource"); AutomationProperties.SetAutomationId(right, "InstitutionMergeTarget"); compare.Children.Add(left); Grid.SetColumn(right, 2); compare.Children.Add(right); editor.AddField("来源（左） → 保留目标（右）", new ContentControl { Content = compare });
        var reason = editor.TextField("确认重复登记的逐项核验理由 *", "", 2000, true, true); var evidence = editor.TextField("重复登记公开证据页面 *", "", 2048, true); var confirm = new CheckBox { Content = "已对照双边独立ID与来源，确认确为重复登记，保留右侧目标" }; editor.AddField("明确重复登记确认 *", confirm); var status = new TextBox { IsReadOnly = true, TextWrapping = TextWrapping.Wrap }; editor.AddField("预览状态", status);
        JsonNode? preview = null; string loadedSource = "", loadedTarget = "", requestKey = "institution-merge-ui-" + Guid.NewGuid().ToString("N"); bool loading = false, saved = false;
        source.TextChanged += (_, _) => { preview = null; confirm.IsChecked = false; }; target.TextChanged += (_, _) => { preview = null; confirm.IsChecked = false; };
        previewButton.Click += async (_, _) =>
        {
            if (loading) return; loading = true; previewButton.IsEnabled = source.IsEnabled = target.IsEnabled = false;
            try { loadedSource = source.Text.Trim(); loadedTarget = target.Text.Trim(); preview = await api.Get("api/admin/institution-merges/preview?source=" + Uri.EscapeDataString(loadedSource) + "&target=" + Uri.EscapeDataString(loadedTarget)); left.Text = "来源机构\n" + InstitutionProfileText(preview["source"]!) + "\n别名与来源：" + MatchJson(preview["source"]!["aliases"]); right.Text = "保留目标\n" + InstitutionProfileText(preview["target"]!) + "\n别名与来源：" + MatchJson(preview["target"]!["aliases"]); confirm.IsChecked = false; status.Text = "已读取当前双边资料。修改任一ID后须重新读取。"; }
            catch (Exception ex) { preview = null; status.Text = ex.Message; } finally { loading = false; previewButton.IsEnabled = source.IsEnabled = target.IsEnabled = true; }
        };
        editor.SaveAction = async () => { if (loading || preview == null || source.Text.Trim() != loadedSource || target.Text.Trim() != loadedTarget || confirm.IsChecked != true) throw new InvalidOperationException("请先读取双边当前资料并明确确认重复登记。"); await api.Post("api/admin/institution-merges", new { requestKey, sourceId = loadedSource, targetId = loadedTarget, sourceVersion = preview["source"]!.Number("version"), targetVersion = preview["target"]!.Number("version"), reason = reason.Text.Trim(), evidenceUrl = evidence.Text.Trim(), duplicateConfirmed = true }); saved = true; };
        editor.Closing += (_, e) => { if (loading) e.Cancel = true; }; return Task.FromResult<string?>(editor.ShowDialog() == true && saved ? loadedTarget : null);
    }
    private Task EditScholarResearchFields(Window owner)
    {
        RequireAccount("ADMIN"); var editor = new RequestEditor(owner, "登记有来源的人物研究领域", "按独立人物ID读取当前登记，再根据公开页面明确记录研究领域。此记录不称本人认证，不从简介或成果主题推断。重试保留本次请求键，旧版登记继续可读。", true, "明确发布来源领域登记") { Width = 800 };
        var id = editor.TextField("独立学者ID *", "", 80, true); var load = new Button { Content = "读取此独立人物的领域登记" }; editor.AddField("读取当前登记", load);
        var identity = new TextBox { IsReadOnly = true, TextWrapping = TextWrapping.Wrap }; editor.AddField("已读取独立人物与版本", identity);
        var values = editor.TextField("有来源研究领域（每行一个名称）", "", 10000, true, true); var source = editor.TextField("研究领域登记来源名称 *", "", 200, true); var url = editor.TextField("研究领域公开来源页面 *", "", 2048, true); var reason = editor.TextField("研究领域核验理由 *", "", 2000, true, true); var confirm = new CheckBox { Content = "已核对独立人物与公开来源，不把简介或署名成果主题当作本人声明" }; editor.AddField("明确来源登记确认 *", confirm);
        JsonNode? loaded = null; string loadedId = "", requestKey = "scholar-fields-ui-" + Guid.NewGuid().ToString("N"); bool loading = false; id.TextChanged += (_, _) => { loaded = null; confirm.IsChecked = false; };
        load.Click += async (_, _) =>
        {
            if (loading) return; loading = true; load.IsEnabled = id.IsEnabled = false;
            try { loadedId = id.Text.Trim(); var person = await api.Get("api/scholars/" + Uri.EscapeDataString(loadedId) + "/portal?section=confirmed&dataset=" + DataScope + "&size=1"); loaded = await api.Get("api/scholars/" + Uri.EscapeDataString(loadedId) + "/fields"); identity.Text = person["scholar"]!.Text("name") + " · " + loadedId + " · 目录版本 " + loaded.Number("revision") + " · 登记版本 " + loaded.Number("fieldRevision"); values.Text = string.Join(Environment.NewLine, loaded["fields"]!.Items().Select(value => value.ToString())); source.Text = loaded.Text("sourceName"); url.Text = loaded.Text("sourceUrl"); confirm.IsChecked = false; }
            catch (Exception ex) { loaded = null; identity.Text = ex.Message; } finally { loading = false; load.IsEnabled = id.IsEnabled = true; }
        };
        editor.SaveAction = async () =>
        {
            if (loading || loaded == null || loadedId != id.Text.Trim() || confirm.IsChecked != true) throw new InvalidOperationException("请先读取并确认具体独立人物与领域来源。");
            string[] fields = values.Text.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).Distinct().ToArray(); if (fields.Length > 20 || fields.Any(field => field.Length > 100)) throw new InvalidOperationException("最多20个领域，每项名称最多100字。");
            await api.Post("api/admin/scholars/" + Uri.EscapeDataString(loadedId) + "/fields", new { requestKey, baseRevision = loaded.Number("revision"), fields, sourceName = source.Text.Trim(), sourceUrl = url.Text.Trim(), reason = reason.Text.Trim() });
        };
        editor.Closing += (_, e) => { if (loading) e.Cancel = true; }; editor.ShowDialog(); return Task.CompletedTask;
    }

    private int scholarDirectoryPage; private long scholarDirectoryTotal; private long? scholarDirectoryRevision; private string? scholarDirectoryQuery, scholarDirectoryDataset; private long scholarSelectionTicket;
    private string ScholarDirectoryCriteria() => $"dataset={DataScope}&q={Uri.EscapeDataString(ScholarSearch.Text.Trim())}&institution={Uri.EscapeDataString(ScholarDirectoryInstitution.Text.Trim())}&field={Uri.EscapeDataString(ScholarDirectoryField.Text.Trim())}&fieldScope={SelectedTag(ScholarDirectoryScope)}&includeDescendants={(ScholarDirectoryDescendants.IsChecked == true ? "true" : "false")}";
    private async Task LoadScholarDirectory(bool reset, int? requestedPage = null)
    {
        if (!reset && requestedPage == null && scholarDirectoryQuery != null && scholarDirectoryDataset == DataScope) return;
        int nextPage = reset ? 0 : requestedPage ?? 0; string criteria = reset || scholarDirectoryQuery == null ? ScholarDirectoryCriteria() : scholarDirectoryQuery; long? revision = reset ? null : scholarDirectoryRevision;
        var response = await api.Get("api/scholars?" + criteria + $"&page={nextPage}&size=20" + (revision.HasValue ? "&revision=" + revision : ""));
        ScholarsGrid.ItemsSource = response["items"]!.Items().Select(item => new ScholarVm(item)).ToList(); ScholarsGrid.SelectedIndex = -1; ScholarName.Text = "请选择独立学者ID"; ScholarBio.Text = "同名与已确认别名可以命中多个独立人物；不会自动关联。"; ScholarResearchDetails.Text = "登记研究领域须有公开来源；不会从简介推断。";
        scholarDirectoryPage = nextPage; scholarDirectoryTotal = response.Number("total"); scholarDirectoryRevision = response.Number("revision"); scholarDirectoryQuery = criteria; scholarDirectoryDataset = DataScope;
        ScholarsPageInfo.Text = $"{nextPage + 1} / {Math.Max(1, (scholarDirectoryTotal + 19) / 20)} 页 · {scholarDirectoryTotal} 人 · 每页20人 · 目录 {scholarDirectoryRevision}"; ScholarsPrevious.IsEnabled = nextPage > 0; ScholarsNext.IsEnabled = (nextPage + 1L) * 20 < scholarDirectoryTotal && (nextPage + 1L) * 20 < 10000;
    }
    private async void ScholarDirectoryPage(object sender, RoutedEventArgs e) => await Run(async () => { if (scholarDirectoryQuery != ScholarDirectoryCriteria() || scholarDirectoryDataset != DataScope) await LoadScholarDirectory(true); else await LoadScholarDirectory(false, scholarDirectoryPage + int.Parse(((Button)sender).Tag.ToString()!)); });
    private async void ResetScholarDirectory(object sender, RoutedEventArgs e)
    {
        ScholarSearch.Clear(); ScholarDirectoryInstitution.Clear(); ScholarDirectoryField.Clear(); ScholarDirectoryScope.SelectedIndex = 0; ScholarDirectoryDescendants.IsChecked = true; await Run(() => LoadScholarDirectory(true));
    }
    private async Task ShowScholarDirectorySelection(ScholarVm scholar)
    {
        long ticket = ++scholarSelectionTicket; ScholarName.Text = scholar.Name + " · " + scholar.Id; ScholarBio.Text = "当前机构：" + scholar.InstitutionName + "\n\n" + scholar.Data.Text("bio") + "\n\n" + scholar.ClaimLabel; ScholarResearchDetails.Text = "正在读取有来源登记的研究领域…";
        try
        {
            var fields = await api.Get("api/scholars/" + Uri.EscapeDataString(scholar.Id) + "/fields" + (scholarDirectoryRevision.HasValue ? "?revision=" + scholarDirectoryRevision : "")); if (ticket != scholarSelectionTicket || (ScholarsGrid.SelectedItem as ScholarVm)?.Id != scholar.Id) return;
            ScholarResearchDetails.Text = "有来源登记研究领域（非本人认证）\n" + string.Join("、", fields["fields"]!.Items().Select(value => value.ToString())) + "\n来源：" + fields.Text("sourceName", "未登记") + "\n" + fields.Text("sourceUrl") + $"\n登记版本 {fields.Number("fieldRevision")} · 目录 {fields.Number("revision")}";
        }
        catch (Exception ex) { if (ticket == scholarSelectionTicket) ScholarResearchDetails.Text = "领域登记未加载：" + ex.Message; }
    }
}
