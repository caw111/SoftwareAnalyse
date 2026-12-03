using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyAdvancedSearch(ApiClient reviewer, string suffix, string output, JsonObject screenshots)
    {
        var originalClient = api; var originalAccount = account?.DeepClone(); var originalAdvanced = advancedSearch;
        int originalPage = Pages.SelectedIndex, oldType = WorkType.SelectedIndex, oldSort = Sort.SelectedIndex, oldSize = WorkPageSize.SelectedIndex;
        string oldScholar = SelectedId(ScholarFilter), oldInstitution = SelectedId(InstitutionFilter), oldField = SelectedId(FieldFilter), oldText = SearchText.Text, oldFrom = YearFrom.Text, oldTo = YearTo.Text; bool? oldExclude = ExcludeRetracted.IsChecked;
        using var anonymous = new ApiClient(ServerAddress.Text);
        string parent = "原生高级父领域" + suffix[..8], child = "原生高级子领域" + suffix[..8];
        string venueA = "原生高级期刊,甲" + suffix[..8], venueB = "原生高级期刊乙" + suffix[..8], publisherA = "原生高级出版,甲" + suffix[..8], publisherB = "原生高级出版乙" + suffix[..8];
        string patentNumber = "CN-NATIVE-ADV-" + suffix, grantBasis = "原生授权公告" + suffix[..8];
        var previousTree = await reviewer.Get("api/fields/tree");
        var nodes = previousTree["nodes"]!.Items().Select(node => new { name = node.Text("name"), parent = (string?)(node.Text("parent").Length > 0 ? node.Text("parent") : null) }).ToList();
        nodes.Add(new { name = parent, parent = (string?)null }); nodes.Add(new { name = child, parent = (string?)parent });
        var tree = await reviewer.Post("api/admin/fields/tree", new { baseRevision = previousTree.Number("catalogRevision"), sourceName = "本机原生合成分类", sourceUrl = "https://example.org/native-advanced/" + suffix, reason = "只用于原生筛选验收，保留原有节点并追加合成父子领域。", nodes });
        object Paper(string key, string scholar, string institution, string date, string venue, string publisher, string oa) => new { type = "PAPER", title = "原生高级筛选" + key + suffix[..8], date, doi = "10.5555/native-advanced-" + suffix + "-" + key, abstractText = "原生高级摘要：独立人物、多机构与版本化子领域。", venue, citationCount = (int?)null, citationSource = (string?)null, oaStatus = oa, simulated = true, sourceKey = "native-advanced-" + suffix + "-" + key, sourceUrl = "https://example.org/native-advanced/" + suffix + "/" + key, sourceUpdatedAt = 1796256000000L, contributors = new[] { new { scholarId = scholar, name = scholar == "S1" ? "张伟" : "李明", role = "AUTHOR", institutionId = institution } }, institutionIds = new[] { institution }, fields = new[] { child }, details = new { publisher } };
        var patent = new { type = "PATENT", title = "原生高级专利筛选" + suffix[..8], date = "2025", identifier = patentNumber, identifierType = "application_number", authority = "合成专利机构", abstractText = "合成授权依据筛选。", venue = "原生高级专利公告", oaStatus = "UNKNOWN", simulated = true, sourceKey = patentNumber, sourceUrl = "https://example.org/native-advanced/" + suffix + "/patent", contributors = new[] { new { scholarId = "S1", name = "张伟", role = "INVENTOR", institutionId = "I1" } }, institutionIds = new[] { "I1" }, fields = new[] { child }, details = new { grantEvidence = grantBasis } };
        await reviewer.Post("api/admin/imports", new { requestKey = "native-advanced-" + suffix, sourceName = "NativeAdvancedSearch", works = new object[] { Paper("a", "S1", "I1", "2024", venueA, publisherA, "OPEN"), Paper("b", "S2", "I2", "2026", venueB, publisherB, "UNKNOWN"), patent } });
        try
        {
            api = anonymous; account = null; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(0); ClearAdvancedSearch();
            SearchText.Clear(); YearFrom.Clear(); YearTo.Clear(); WorkType.SelectedIndex = Sort.SelectedIndex = InstitutionFilter.SelectedIndex = ScholarFilter.SelectedIndex = FieldFilter.SelectedIndex = 0; WorkPageSize.SelectedIndex = 0; ExcludeRetracted.IsChecked = false;
            await Search(true);
            await CoreApplyAdvancedFilters(parent, venueA, venueB, publisherA, publisherB, output, screenshots);
            AssertSmoke(advancedSearch != null && advancedSearch.Values["type"].ToHashSet().SetEquals(new[] { "PAPER", "PATENT" }) && advancedSearch.Values["scholar"].ToHashSet().SetEquals(new[] { "S1", "S2" }), "高级多选类型或独立人物未保存。");
            string query = Query(false); var keys = query.Split('&').Select(value => value.Split('=', 2)).ToList();
            foreach (string key in new[] { "type", "scholar", "institution", "venue", "publisher", "oa" }) AssertSmoke(keys.Count(value => value[0] == key) == 2, "高级筛选没有发送重复参数：" + key);
            AssertSmoke(keys.Where(value => value[0] == "venue").Any(value => Uri.UnescapeDataString(value[1]) == venueA), "实体名称内的逗号被错误拆分。");
            AssertSmoke(total == 2 && WorkList.Items.Count == 2 && WorkList.Items.OfType<WorkVm>().All(work => work.Type == "PAPER") && WorkList.Items.OfType<WorkVm>().Select(work => work.DateLabel).SequenceEqual(new[] { "2024", "2026" }), "高级交集、子领域或年份升序没有作用于真实目录。");
            AssertSmoke(WorkList.Items.OfType<WorkVm>().All(work => work.SearchIdentity.Contains("10.5555/native-advanced-") && work.SearchAbstract.Contains("原生高级摘要") && work.SearchProvenance.Contains("NativeAdvancedSearch") && !work.SearchProvenance.Contains("未知")), "结果卡片缺少 DOI、摘要或来源更新时间。");
            var stats = await api.Get("api/statistics?" + StatisticsQuery()); AssertSmoke(stats.Number("revision") == release && stats["metrics"]!.Number("total") == 2, "高级统计没有使用同版相同条件。");
            AssertSmoke(AppliedFilterSummary.ToolTip?.ToString()?.Contains("includeDescendants") == true, "搜索响应没有保留实际生效条件。");
            CoreAdvancedCapture(this, "core-advanced-results", output, screenshots);
            var applied = advancedSearch; object source = WorkList.ItemsSource; int selectedPage = page; long? selectedRelease = release;
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "1")); await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "0"));
            AssertSmoke(ReferenceEquals(applied, advancedSearch) && Query(false) == query && ReferenceEquals(source, WorkList.ItemsSource), "返回搜索页丢失高级条件或重新覆盖结果。");
            await CoreCancelAdvancedLogin(output, screenshots); AssertSmoke(account == null && ReferenceEquals(api, anonymous) && ReferenceEquals(applied, advancedSearch) && Query(false) == query && ReferenceEquals(source, WorkList.ItemsSource) && release == selectedRelease, "取消登录丢失高级检索上下文。");
            YearFrom.Text = "9999"; await CoreClick(SearchButton); AssertSmoke(Banner.Visibility == Visibility.Visible && ReferenceEquals(applied, advancedSearch) && ReferenceEquals(source, WorkList.ItemsSource) && page == selectedPage && release == selectedRelease, "失败请求丢失高级条件或上一可用结果。"); YearFrom.Clear(); Banner.Visibility = Visibility.Collapsed;
            await CoreCancelAdvancedFilters(output, screenshots); AssertSmoke(ReferenceEquals(applied, advancedSearch) && Query(false) == query, "取消高级编辑覆盖了已应用条件。");
            await CoreClick(CoreControls<Button>(this).Single(button => Equals(button.Content, "重置"))); AssertSmoke(advancedSearch == null && !Query(false).Contains("publisher=") && !Query(false).Contains("scholar="), "重置没有清除高级条件。");
            await CoreApplyAdvancedPatent(patentNumber, grantBasis, false, output, screenshots); AssertSmoke(total == 1 && WorkList.Items.OfType<WorkVm>().Single().Identifier == patentNumber, "原生类型专属条件没有定位到合成专利。");
            var patentFilters = advancedSearch; string patentQuery = Query(false); await CoreApplyAdvancedPatent(patentNumber, grantBasis, true, output, screenshots); AssertSmoke(ReferenceEquals(patentFilters, advancedSearch) && Query(false) == patentQuery, "取消类型切换丢失已应用专属条件。");
            WorkType.SelectedIndex = 3; AssertSmoke(advancedSearch == null && !Query(false).Contains("patentNumber="), "切换基础类型没有移除高级专属条件。");
            api = reviewer; account = await reviewer.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(7);
            long? pinnedSearchRelease = release;
            await CoreInspectFieldTaxonomy(parent, child, previousTree.Number("catalogRevision"), tree.Number("taxonomyRevision"), output, screenshots);
            AssertSmoke(release == pinnedSearchRelease && (await reviewer.Get("api/works?" + patentQuery)).Number("total") == 1, "分类树发布改变了已有搜索所固定的目录或旧版结果。");
        }
        finally
        {
            updatingBasicSearch = true;
            try { advancedSearch = originalAdvanced; SearchText.Text = oldText; YearFrom.Text = oldFrom; YearTo.Text = oldTo; WorkType.SelectedIndex = oldType; Sort.SelectedIndex = oldSort; WorkPageSize.SelectedIndex = oldSize; ScholarFilter.SelectedValue = oldScholar; InstitutionFilter.SelectedValue = oldInstitution; FieldFilter.SelectedValue = oldField; ExcludeRetracted.IsChecked = oldExclude; }
            finally { updatingBasicSearch = false; }
            api = originalClient; account = originalAccount; activeQuery = null; release = null; page = 0; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); if (CanAccessPage(originalPage)) SwitchPage(originalPage); busy = true;
        }
    }
    private static T CoreAdvancedControl<T>(RequestEditor editor, string id) where T : FrameworkElement => CoreControls<T>(editor).Single(control => AutomationProperties.GetAutomationId(control) == id);
    private static void CoreAdvancedCapture(Window window, string name, string output, JsonObject screenshots) { CoreCapture(window, Path.Combine(Path.GetDirectoryName(output)!, name + ".png")); screenshots[name] = name + ".png"; }
    private async Task CoreDriveAdvancedModal(Func<RequestEditor, int, int> step)
    {
        Exception? failure = null; int stage = 0; bool visited = false; DateTime deadline = DateTime.UtcNow.AddSeconds(60);
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(window => window.Title == "高级成果筛选" && window.IsVisible); if (editor == null) return; visited = true;
            if (failure != null) { editor.Close(); return; }
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("高级筛选原生表单超时，阶段 " + stage);
                editor.UpdateLayout(); var error = CoreControls<TextBlock>(editor).Single(control => AutomationProperties.GetAutomationId(control) == "RequestError"); if (error.Text.Length > 0) throw new InvalidOperationException(error.Text);
                stage = step(editor, stage);
            }
            catch (Exception ex) { failure = ex; editor.Close(); }
        };
        timer.Start(); try { await CoreClick(AdvancedSearchButton); } finally { timer.Stop(); }
        if (failure != null) throw failure; AssertSmoke(visited && Banner.Visibility != Visibility.Visible, "高级筛选表单未成功打开或提交：" + BannerText.Text);
    }
    private async Task CoreApplyAdvancedFilters(string parent, string venueA, string venueB, string publisherA, string publisherB, string output, JsonObject screenshots)
    {
        Sort.SelectedIndex = 4;
        await CoreDriveAdvancedModal((editor, stage) =>
        {
            var tabs = CoreAdvancedControl<TabControl>(editor, "AdvancedSearchTabs");
            if (stage == 0)
            {
                tabs.SelectedIndex = 0; editor.UpdateLayout(); CoreAdvancedControl<CheckBox>(editor, "Advanced-type-PAPER").IsChecked = true; CoreAdvancedControl<CheckBox>(editor, "Advanced-type-PATENT").IsChecked = true;
                var institutions = CoreAdvancedControl<ListBox>(editor, "Advanced-institutions"); foreach (var item in institutions.Items.OfType<ReferenceItem>().Where(item => item.Id is "I1" or "I2")) institutions.SelectedItems.Add(item);
                CoreControls<CheckBox>(editor).Single(check => AutomationProperties.GetName(check) == "选择领域 " + parent).IsChecked = true; AssertSmoke(CoreAdvancedControl<CheckBox>(editor, "Advanced-descendants").IsChecked == true, "高级领域没有默认包含子树。");
                CoreAdvancedCapture(editor, "core-advanced-general", output, screenshots); CoreAdvancedControl<TreeView>(editor, "Advanced-fields").BringIntoView(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-fields", output, screenshots);
                tabs.SelectedIndex = 1; editor.UpdateLayout(); CoreAdvancedControl<TextBox>(editor, "Advanced-scholar-query").Text = "S1"; CoreAdvancedControl<Button>(editor, "Advanced-scholar-find").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1;
            }
            if (stage is 1 or 2)
            {
                var find = CoreAdvancedControl<Button>(editor, "Advanced-scholar-find"); if (!find.IsEnabled) return stage; string id = stage == 1 ? "S1" : "S2";
                var candidates = CoreAdvancedControl<ListBox>(editor, "Advanced-scholar-candidates"); candidates.SelectedItem = candidates.Items.OfType<ScholarVm>().Single(person => person.Id == id); CoreAdvancedControl<Button>(editor, "Advanced-scholar-add").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                if (stage == 1) { CoreAdvancedControl<TextBox>(editor, "Advanced-scholar-query").Text = "S2"; find.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 2; }
                var chosen = CoreAdvancedControl<ListBox>(editor, "Advanced-scholar-selected"); AssertSmoke(chosen.Items.OfType<ReferenceItem>().Select(person => person.Id).ToHashSet().SetEquals(new[] { "S1", "S2" }), "未通过原生按钮保存两个独立人物。"); chosen.BringIntoView(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-scholars", output, screenshots);
                tabs.SelectedIndex = 2; editor.UpdateLayout(); CoreAdvancedControl<TextBox>(editor, "Advanced-venue").Text = venueA + Environment.NewLine + venueB; CoreAdvancedControl<TextBox>(editor, "Advanced-publisher").Text = publisherA + Environment.NewLine + publisherB;
                CoreAdvancedControl<CheckBox>(editor, "Advanced-oa-OPEN").IsChecked = true; CoreAdvancedControl<CheckBox>(editor, "Advanced-oa-UNKNOWN").IsChecked = true; AssertSmoke(CoreAdvancedControl<ComboBox>(editor, "Advanced-institution-scope").SelectedValue?.ToString() == "same_contribution", "高级机构交集默认口径不正确。");
                var outer = (ScrollViewer)editor.Content; outer.ScrollToTop(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-common-top", output, screenshots); outer.ScrollToEnd(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-common-bottom", output, screenshots);
                CoreAdvancedControl<Button>(editor, "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 3;
            }
            return stage;
        });
    }
    private async Task CoreCancelAdvancedFilters(string output, JsonObject screenshots)
    {
        await CoreDriveAdvancedModal((editor, stage) =>
        {
            if (stage != 0) return stage; var tabs = CoreAdvancedControl<TabControl>(editor, "AdvancedSearchTabs"); tabs.SelectedIndex = 2; editor.UpdateLayout(); CoreAdvancedControl<TextBox>(editor, "Advanced-venue").Text = "取消编辑，不得影响原条件"; CoreAdvancedCapture(editor, "core-advanced-cancel", output, screenshots); editor.Close(); return 1;
        });
    }
    private async Task CoreCancelAdvancedLogin(string output, JsonObject screenshots)
    {
        bool seen = false; DateTime deadline = DateTime.UtcNow.AddSeconds(30); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var login = Application.Current.Windows.OfType<LoginWindow>().FirstOrDefault(window => window.IsVisible); if (login == null) return;
            seen = true; login.Close(); timer.Stop();
        };
        timer.Start(); try { await CoreClick(SessionButton); } finally { timer.Stop(); }
        AssertSmoke(seen && DateTime.UtcNow <= deadline, "高级检索未通过原生登录窗口取消。"); CoreAdvancedCapture(this, "core-advanced-login-cancel", output, screenshots);
    }
    private async Task CoreApplyAdvancedPatent(string number, string basis, bool cancelTypeChange, string output, JsonObject screenshots)
    {
        await CoreDriveAdvancedModal((editor, stage) =>
        {
            if (stage != 0) return stage; var tabs = CoreAdvancedControl<TabControl>(editor, "AdvancedSearchTabs"); tabs.SelectedIndex = 0; editor.UpdateLayout();
            if (cancelTypeChange)
            {
                CoreAdvancedControl<CheckBox>(editor, "Advanced-type-PATENT").IsChecked = false; CoreAdvancedControl<CheckBox>(editor, "Advanced-type-PROJECT").IsChecked = true; tabs.SelectedIndex = 3; editor.UpdateLayout();
                AssertSmoke(CoreAdvancedControl<TextBox>(editor, "Advanced-patentNumber").Text.Length == 0 && !CoreAdvancedControl<TextBox>(editor, "Advanced-patentNumber").IsEnabled && CoreAdvancedControl<TextBox>(editor, "Advanced-projectNumber").IsEnabled && CoreControls<TextBlock>(editor).Any(text => text.Text.Contains("已移除不再适用")), "切换单一类型未清理并提示专属字段。");
                CoreAdvancedCapture(editor, "core-advanced-type-change", output, screenshots); editor.Close(); return 1;
            }
            CoreAdvancedControl<CheckBox>(editor, "Advanced-type-PATENT").IsChecked = true; tabs.SelectedIndex = 3; editor.UpdateLayout(); CoreAdvancedControl<TextBox>(editor, "Advanced-patentNumber").Text = number; CoreAdvancedControl<TextBox>(editor, "Advanced-grantBasis").Text = basis;
            CoreAdvancedControl<TextBox>(editor, "Advanced-grantBasis").BringIntoView(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-patent-properties", output, screenshots); ((ScrollViewer)editor.Content).ScrollToEnd(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-patent-submit", output, screenshots); CoreAdvancedControl<Button>(editor, "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1;
        });
    }
    private async Task CoreInspectFieldTaxonomy(string parent, string child, long oldRevision, long expectedTaxonomy, string output, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; DateTime deadline = DateTime.UtcNow.AddSeconds(40); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(window => window.Title == "维护领域分类树" && window.IsVisible); if (editor == null) return;
            if (failure != null) { editor.Close(); return; }
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("领域树历史查看超时。"); editor.UpdateLayout();
                var source = CoreControls<TextBox>(editor).Single(control => AutomationProperties.GetName(control) == "全部节点：每行 领域名 | 父领域名（根节点留空；名称内 | 写作 \\|，反斜杠写作 \\\\）");
                var load = CoreControls<Button>(editor).Single(button => Equals(button.Content, "读取指定版本到编辑区"));
                if (stage == 0)
                {
                    AssertSmoke(source.Text.Contains(parent) && source.Text.Contains(child), "管理端没有展示完整领域父子树。"); source.BringIntoView(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-taxonomy-current", output, screenshots);
                    CoreControls<TextBox>(editor).Single(control => AutomationProperties.GetName(control) == "查看目录版本（留空读取当前）").Text = oldRevision.ToString(); stage = 1; load.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                if (stage == 1 && load.IsEnabled)
                {
                    AssertSmoke(!source.Text.Contains(parent) && !source.Text.Contains(child), "管理端读取旧版时错误展示最新分类树。"); ((ScrollViewer)editor.Content).ScrollToEnd(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-taxonomy-history-cancel", output, screenshots); stage = 2; editor.Close();
                }
            }
            catch (Exception ex) { failure = ex; editor.Close(); }
        };
        timer.Start(); try { await ShowFieldTaxonomyEditor(); } finally { timer.Stop(); }
        if (failure != null) throw failure; AssertSmoke(stage == 2 && (await api.Get("api/fields/tree")).Number("taxonomyRevision") == expectedTaxonomy, "只读旧分类或取消编辑意外发布了新树。");
        var before = await api.Get("api/fields/tree"); string escapedNode = "原生转义|领域\\" + child;
        static string EscapeNode(string value) => value.Replace("\\", "\\\\").Replace("|", "\\|");
        var saveTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) }; stage = 0; deadline = DateTime.UtcNow.AddSeconds(40);
        saveTimer.Tick += (_, _) =>
        {
            var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(window => window.Title == "维护领域分类树" && window.IsVisible); if (editor == null) return;
            if (failure != null) { editor.Close(); return; }
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("原生明确发布领域树超时。"); editor.UpdateLayout(); var error = CoreControls<TextBlock>(editor).Single(control => AutomationProperties.GetAutomationId(control) == "RequestError"); if (error.Text.Length > 0) throw new InvalidOperationException(error.Text);
                if (stage != 0) return;
                CoreControls<TextBox>(editor).Single(control => AutomationProperties.GetName(control) == "分类来源名称 *").Text = "原生表单明确发布分类";
                CoreControls<TextBox>(editor).Single(control => AutomationProperties.GetName(control) == "分类来源页面 *").Text = "https://example.org/native-taxonomy-save";
                var source = CoreControls<TextBox>(editor).Single(control => AutomationProperties.GetName(control).StartsWith("全部节点：每行 领域名 | 父领域名")); source.Text += Environment.NewLine + EscapeNode(escapedNode) + " | " + EscapeNode(parent);
                CoreControls<TextBox>(editor).Single(control => AutomationProperties.GetName(control) == "本次替换的核验依据 *").Text = "原生明确核对完整树后发布；保留原节点并验证分隔符与反斜杠名称的无损解析。";
                CoreControls<CheckBox>(editor).Single(control => AutomationProperties.GetName(control) == "确认整树替换 *").IsChecked = true;
                var scroll = (ScrollViewer)editor.Content; scroll.ScrollToTop(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-taxonomy-save-top", output, screenshots); scroll.ScrollToEnd(); editor.UpdateLayout(); CoreAdvancedCapture(editor, "core-advanced-taxonomy-save-bottom", output, screenshots);
                stage = 1; CoreAdvancedControl<Button>(editor, "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            }
            catch (Exception ex) { failure = ex; editor.Close(); }
        };
        saveTimer.Start(); try { await ShowFieldTaxonomyEditor(); } finally { saveTimer.Stop(); }
        if (failure != null) throw failure;
        var published = await api.Get("api/fields/tree"); var history = await api.Get("api/fields/tree?revision=" + before.Number("catalogRevision"));
        var oldNodes = before["nodes"]!.Items().Select(node => (node.Text("name"), node.Text("parent"))).ToHashSet(); var newNodes = published["nodes"]!.Items().Select(node => (node.Text("name"), node.Text("parent"))).ToHashSet();
        AssertSmoke(stage == 1 && published.Number("taxonomyRevision") > before.Number("taxonomyRevision") && published.Text("sourceName") == "原生表单明确发布分类" && newNodes.Count == oldNodes.Count + 1 && oldNodes.IsSubsetOf(newNodes) && newNodes.Contains((escapedNode, parent)), "原生分类树发布未创建新版本，或转义解析覆盖了原节点。");
        AssertSmoke(history.Number("taxonomyRevision") == before.Number("taxonomyRevision") && history["nodes"]!.Items().All(node => node.Text("name") != escapedNode), "分类树发布覆盖了旧版分类与来源。");
    }
}
