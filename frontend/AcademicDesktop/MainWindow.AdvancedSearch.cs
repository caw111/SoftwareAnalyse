using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private sealed record AdvancedSearchState(Dictionary<string, string[]> Values, bool IncludeDescendants, string InstitutionScope);
    private AdvancedSearchState? advancedSearch;
    private bool updatingBasicSearch;
    private static readonly (string Key, string Label, string Type)[] AdvancedProperties =
    [
        ("patentInventor", "发明人", "PATENT"), ("patentApplicant", "申请人", "PATENT"), ("patentHolder", "专利权人", "PATENT"), ("patentNumber", "专利号 / 申请号", "PATENT"), ("grantBasis", "授权依据", "PATENT"),
        ("projectLead", "项目负责人", "PROJECT"), ("funder", "资助机构", "PROJECT"), ("projectNumber", "项目编号（原批准号／科学部编号／来源号）", "PROJECT"),
        ("awardName", "奖励名称", "AWARD"), ("awardAuthority", "授奖机构", "AWARD"), ("awardObject", "获奖对象", "AWARD")
    ];
    private void ClearAdvancedSearch()
    {
        advancedSearch = null;
        if (AppliedFilterSummary != null) { AppliedFilterSummary.Text = "基础筛选生效 · 高级筛选可多选；同维度任一匹配，跨维度同时满足"; AppliedFilterSummary.ToolTip = null; }
    }
    private void BasicSearchFilterChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!ready || updatingBasicSearch || advancedSearch == null) return;
        ClearAdvancedSearch();
        AppliedFilterSummary.Text = "已切回基础筛选并移除高级条件 · 关键词、年份、排序仍保留";
    }
    private async void AdvancedSearchClick(object sender, RoutedEventArgs e) => await Run(ShowAdvancedSearch);
    private async Task ShowAdvancedSearch()
    {
        var referenceTask = api.Get("api/reference" + (release.HasValue ? "?revision=" + release : ""));
        var treeTask = api.Get("api/fields/tree" + (release.HasValue ? "?revision=" + release : ""));
        await Task.WhenAll(referenceTask, treeTask);
        var reference = await referenceTask; var taxonomy = await treeTask;
        var initial = advancedSearch?.Values.ToDictionary(item => item.Key, item => item.Value.ToArray()) ?? new Dictionary<string, string[]>
        {
            ["type"] = SelectedTag(WorkType).Length > 0 ? [SelectedTag(WorkType)] : [],
            ["institution"] = SelectedId(InstitutionFilter).Length > 0 ? [SelectedId(InstitutionFilter)] : [],
            ["scholar"] = SelectedId(ScholarFilter).Length > 0 ? [SelectedId(ScholarFilter)] : [],
            ["field"] = SelectedId(FieldFilter).Length > 0 ? [SelectedId(FieldFilter)] : []
        };
        string[] Selected(string key) => initial.GetValueOrDefault(key, []);
        var editor = new RequestEditor(this, "高级成果筛选", "同维度多个值为“任一匹配”，不同维度须同时满足。应用后替换基础的类型、人物、机构和领域；关键词、年份、排序与有效性仍共享。取消保留原条件。", true, "应用高级条件并检索") { Width = 820 };
        var tabs = new TabControl { Height = 430 }; AutomationProperties.SetAutomationId(tabs, "AdvancedSearchTabs"); editor.AddField("高级筛选维度", tabs);
        StackPanel Section(string title)
        {
            var panel = new StackPanel { Margin = new Thickness(8) };
            tabs.Items.Add(new TabItem { Header = title, Content = new ScrollViewer { Content = panel, VerticalScrollBarVisibility = ScrollBarVisibility.Auto } }); return panel;
        }
        void Field(Panel panel, string label, Control control, string id)
        {
            panel.Children.Add(Text(label, 12, true)); AutomationProperties.SetAutomationId(control, id); AutomationProperties.SetName(control, label); control.Margin = new Thickness(0, 0, 0, 12); panel.Children.Add(control);
        }
        TextBox Lines(Panel panel, string key, string label)
        {
            var box = new TextBox { Text = string.Join(Environment.NewLine, Selected(key)), AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, Height = 72, MaxLength = 20000, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            Field(panel, label + "（每行一个，名称中的逗号保留）", box, "Advanced-" + key); return box;
        }
        var general = Section("类型、机构与领域");
        var typePanel = new WrapPanel(); var types = new Dictionary<string, CheckBox>();
        foreach (string type in new[] { "PAPER", "PATENT", "PROJECT", "AWARD" })
        {
            var check = new CheckBox { Content = Labels.Type(type), IsChecked = Selected("type").Contains(type), Margin = new Thickness(0, 0, 18, 8) }; AutomationProperties.SetAutomationId(check, "Advanced-type-" + type); types[type] = check; typePanel.Children.Add(check);
        }
        general.Children.Add(Text("成果类型（不选表示全部类型）", 12, true)); general.Children.Add(typePanel);
        var institutions = new ListBox { Height = 130, SelectionMode = SelectionMode.Multiple, DisplayMemberPath = "Name", ItemsSource = reference["institutions"]!.Items().Select(item => new ReferenceItem(item.Text("id"), item.Text("name") + "（" + item.Text("id") + "）")).ToList() };
        foreach (ReferenceItem item in institutions.Items) if (Selected("institution").Contains(item.Id)) institutions.SelectedItems.Add(item);
        Field(general, "来源贡献机构（可多选独立ID）", institutions, "Advanced-institutions");
        var fieldTree = new TreeView { Height = 220 }; var fields = new Dictionary<string, CheckBox>();
        var nodes = taxonomy["nodes"]!.Items().ToList();
        var items = new Dictionary<string, TreeViewItem>();
        foreach (var node in nodes)
        {
            string name = node.Text("name"); var check = new CheckBox { Content = name, IsChecked = Selected("field").Contains(name), ToolTip = $"父领域：{node.Text("parent", "无")}\n分类来源：{node.Text("sourceName", "未提供")}\n{node.Text("sourceUrl")}\n分类版本：{taxonomy.Number("taxonomyRevision")}" };
            AutomationProperties.SetName(check, "选择领域 " + name); fields[name] = check; items[name] = new TreeViewItem { Header = check, IsExpanded = true };
        }
        foreach (var node in nodes)
        {
            string name = node.Text("name"), parent = node.Text("parent");
            if (parent.Length > 0 && parent != name && items.TryGetValue(parent, out var parentItem)) parentItem.Items.Add(items[name]); else fieldTree.Items.Add(items[name]);
        }
        foreach (string missing in reference["fields"]!.Items().Select(field => field.Text("name")).Concat(Selected("field")).Distinct().Where(name => name != "__UNCLASSIFIED__" && !fields.ContainsKey(name)))
        {
            var check = new CheckBox { Content = missing + "（来源标签，尚未登记分类层级）", IsChecked = Selected("field").Contains(missing), ToolTip = "成果原有来源领域标签；尚无已登记的分类层级与分类来源。" }; AutomationProperties.SetName(check, "选择领域 " + missing); fields[missing] = check; fieldTree.Items.Add(new TreeViewItem { Header = check });
        }
        Field(general, "领域树 · 分类版本 " + taxonomy.Number("taxonomyRevision"), fieldTree, "Advanced-fields");
        var unclassified = new CheckBox { Content = "未分类（没有任何领域标签的成果）", IsChecked = Selected("field").Contains("__UNCLASSIFIED__"), Margin = new Thickness(0, 0, 0, 8) }; AutomationProperties.SetAutomationId(unclassified, "Advanced-unclassified"); general.Children.Add(unclassified);
        var descendants = new CheckBox { Content = "包含已选领域的全部子领域", IsChecked = advancedSearch?.IncludeDescendants ?? true }; AutomationProperties.SetAutomationId(descendants, "Advanced-descendants"); general.Children.Add(descendants);
        var people = Section("独立人物"); people.Children.Add(Text("按姓名或独立 ID 分页查找，再手动加入。不会仅凭名称自动关联，也不局限于首页100人。", 12));
        var scholarQuery = new TextBox { MaxLength = 80 }; Field(people, "学者姓名或独立ID", scholarQuery, "Advanced-scholar-query");
        var find = new Button { Content = "查找学者" }; AutomationProperties.SetAutomationId(find, "Advanced-scholar-find"); people.Children.Add(find);
        var candidateStatus = Text("请查找并明确选择独立人物。", 12); people.Children.Add(candidateStatus);
        var candidates = new ListBox { Height = 140, DisplayMemberPath = "Label" }; Field(people, "候选人物（姓名、独立ID与当前机构）", candidates, "Advanced-scholar-candidates");
        var scholarNavigation = new WrapPanel(); var previous = new Button { Content = "学者上一页", IsEnabled = false }; var next = new Button { Content = "学者下一页", IsEnabled = false }; var add = new Button { Content = "加入选中人物" }; foreach (var button in new[] { previous, next, add }) scholarNavigation.Children.Add(button); people.Children.Add(scholarNavigation);
        AutomationProperties.SetAutomationId(previous, "Advanced-scholar-previous"); AutomationProperties.SetAutomationId(next, "Advanced-scholar-next"); AutomationProperties.SetAutomationId(add, "Advanced-scholar-add");
        var chosenPeople = new List<ReferenceItem>();
        foreach (string id in Selected("scholar"))
        {
            var known = ScholarFilter.Items.OfType<ScholarVm>().FirstOrDefault(person => person.Id == id); chosenPeople.Add(new(id, known == null ? id : known.Label));
        }
        var chosen = new ListBox { Height = 100, SelectionMode = SelectionMode.Multiple, DisplayMemberPath = "Name" }; Field(people, "已选独立人物", chosen, "Advanced-scholar-selected");
        void RefreshPeople() => chosen.ItemsSource = chosenPeople.ToList(); RefreshPeople();
        var remove = new Button { Content = "移除选中人物" }; people.Children.Add(remove); remove.Click += (_, _) => { foreach (var item in chosen.SelectedItems.OfType<ReferenceItem>().ToList()) chosenPeople.Remove(item); RefreshPeople(); };
        add.Click += (_, _) => { if (candidates.SelectedItem is ScholarVm person && chosenPeople.All(item => item.Id != person.Id)) { chosenPeople.Add(new(person.Id, person.Label)); RefreshPeople(); } };
        int scholarPage = 0; bool loading = false;
        async Task FindScholars(int delta, bool reset)
        {
            if (loading) return; loading = true; find.IsEnabled = previous.IsEnabled = next.IsEnabled = scholarQuery.IsEnabled = false;
            int requested = reset ? 0 : scholarPage + delta;
            try
            {
                var result = await api.Get($"api/scholars?dataset={DataScope}&q={Uri.EscapeDataString(scholarQuery.Text.Trim())}&page={requested}&size=20");
                candidates.ItemsSource = result["items"]!.Items().Select(item => new ScholarVm(item)).ToList(); scholarPage = requested;
                long totalPeople = result.Number("total"); candidateStatus.Text = $"{totalPeople} 位候选 · 第 {scholarPage + 1}/{Math.Max(1, (totalPeople + 19) / 20)} 页 · 每页20人"; previous.IsEnabled = scholarPage > 0; next.IsEnabled = (scholarPage + 1L) * 20 < totalPeople;
            }
            catch (Exception ex) { candidateStatus.Text = ex.Message; previous.IsEnabled = scholarPage > 0; }
            finally { loading = false; find.IsEnabled = scholarQuery.IsEnabled = true; }
        }
        find.Click += async (_, _) => await FindScholars(0, true); previous.Click += async (_, _) => await FindScholars(-1, false); next.Click += async (_, _) => await FindScholars(1, false);
        var common = Section("载体、出版与机构范围");
        var venue = Lines(common, "venue", "载体名称片段"); var publisher = Lines(common, "publisher", "出版商名称片段（论文）");
        var oaPanel = new WrapPanel(); var oa = new Dictionary<string, CheckBox>(); common.Children.Add(Text("论文开放状态（不选表示不限）", 12, true)); common.Children.Add(oaPanel);
        foreach (var (key, label) in new[] { ("OPEN", "已知开放"), ("NOT_FOUND", "未发现开放版本"), ("UNKNOWN", "未知") })
        {
            var check = new CheckBox { Content = label, IsChecked = Selected("oa").Contains(key), Margin = new Thickness(0, 0, 14, 12) }; AutomationProperties.SetAutomationId(check, "Advanced-oa-" + key); oa[key] = check; oaPanel.Children.Add(check);
        }
        common.Children.Add(Text("出版商与开放状态仅筛选论文；明确选择其他类型时请先移除这些论文条件。", 12));
        var scope = new ComboBox { ItemsSource = new[] { new ReferenceItem("same_contribution", "同一贡献：所选人物在所选机构的署名（默认）"), new ReferenceItem("any_contribution", "任意贡献：成果含所选人物及机构，可属于不同贡献者") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedValue = advancedSearch?.InstitutionScope ?? "same_contribution" }; Field(common, "人物与机构的交集范围", scope, "Advanced-institution-scope");
        common.Children.Add(Text("未选人物时，两种范围均按成果包含所选机构筛选。机构使用成果署名与已复核多机构映射，不以人物当前单位推断。", 12));
        var propertyPanel = Section("类型专属条件"); propertyPanel.Children.Add(Text("仅明确选择一个对应成果类型时可填写。每行一个片段值；同一字段任一匹配，不同字段同时满足。切换类型会移除不再适用的专属条件。", 12));
        var propertyNotice = Text("", 12, false, "#80591B"); propertyPanel.Children.Add(propertyNotice);
        var propertyBoxes = new Dictionary<string, TextBox>(); foreach (var property in AdvancedProperties) propertyBoxes[property.Key] = Lines(propertyPanel, property.Key, Labels.Type(property.Type) + " · " + property.Label);
        void RefreshProperties(bool removeInvalid)
        {
            string[] selectedTypes = types.Where(item => item.Value.IsChecked == true).Select(item => item.Key).ToArray(); bool removed = false;
            foreach (var property in AdvancedProperties)
            {
                var box = propertyBoxes[property.Key]; bool valid = selectedTypes.Length == 1 && selectedTypes[0] == property.Type;
                if (!valid && removeInvalid && box.Text.Length > 0) { box.Clear(); removed = true; } box.IsEnabled = valid;
            }
            if (removed) propertyNotice.Text = "类型已变化：已移除不再适用的专属条件；人物、机构、领域等通用条件保留。";
        }
        RefreshProperties(false); foreach (var check in types.Values) { check.Checked += (_, _) => RefreshProperties(true); check.Unchecked += (_, _) => RefreshProperties(true); }
        string[] ReadLines(TextBox box) => box.Text.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).Distinct().ToArray();
        AdvancedSearchState? applied = null;
        editor.SaveAction = () =>
        {
            if (loading) throw new InvalidOperationException("请等待人物候选查找结束。");
            var values = new Dictionary<string, string[]>
            {
                ["type"] = types.Where(item => item.Value.IsChecked == true).Select(item => item.Key).ToArray(), ["institution"] = institutions.SelectedItems.OfType<ReferenceItem>().Select(item => item.Id).ToArray(),
                ["scholar"] = chosenPeople.Select(item => item.Id).ToArray(), ["field"] = fields.Where(item => item.Value.IsChecked == true).Select(item => item.Key).Concat(unclassified.IsChecked == true ? ["__UNCLASSIFIED__"] : Array.Empty<string>()).ToArray(),
                ["venue"] = ReadLines(venue), ["publisher"] = ReadLines(publisher), ["oa"] = oa.Where(item => item.Value.IsChecked == true).Select(item => item.Key).ToArray()
            };
            foreach (var property in AdvancedProperties)
            {
                string[] lines = ReadLines(propertyBoxes[property.Key]); if (lines.Length > 0 && (values["type"].Length != 1 || values["type"][0] != property.Type)) throw new InvalidOperationException("请明确选择唯一的" + Labels.Type(property.Type) + "类型，或移除其专属条件。"); values[property.Key] = lines;
            }
            if ((values["publisher"].Length > 0 || values["oa"].Length > 0) && values["type"].Length > 0 && !values["type"].Contains("PAPER")) throw new InvalidOperationException("出版商与开放状态仅适用于论文；请包含论文类型或移除这两项条件。");
            foreach (var item in values)
            {
                int limit = item.Key switch { "type" => 12, "scholar" or "institution" => 80, "field" => 100, "venue" => 300, "publisher" => 200, "oa" => 20, _ => 500 };
                if (item.Value.Length > 20 || item.Value.Any(value => value.Length > limit)) throw new InvalidOperationException(AdvancedDimensionName(item.Key) + $"最多20项，每项最多{limit}字。");
            }
            applied = new(values, descendants.IsChecked == true, SelectedId(scope)); return Task.CompletedTask;
        };
        editor.Closing += (_, e) => { if (loading) e.Cancel = true; };
        if (editor.ShowDialog() != true || applied == null) return;
        updatingBasicSearch = true;
        try { WorkType.SelectedIndex = InstitutionFilter.SelectedIndex = ScholarFilter.SelectedIndex = FieldFilter.SelectedIndex = 0; advancedSearch = applied; }
        finally { updatingBasicSearch = false; }
        AppliedFilterSummary.Text = "高级条件生效 · " + string.Join("；", applied.Values.Where(item => item.Value.Length > 0).Select(item => AdvancedDimensionName(item.Key) + " " + item.Value.Length + "项")) + (applied.IncludeDescendants ? " · 含子领域" : " · 仅所选领域") + (applied.InstitutionScope == "any_contribution" ? " · 任意贡献机构" : " · 同一贡献机构");
        try { await Search(true); }
        catch { AppliedFilterSummary.Text = "高级条件已保留 · 本次请求未完成，已有结果未更新"; throw; }
    }
    private static string AdvancedDimensionName(string key) => key switch
    {
        "type" => "类型", "institution" => "机构", "scholar" => "人物", "field" => "领域", "venue" => "载体", "publisher" => "出版商", "oa" => "开放状态", _ => AdvancedProperties.FirstOrDefault(property => property.Key == key).Label ?? key
    };

    private async void EditFieldTaxonomy(object sender, RoutedEventArgs e) => await Run(ShowFieldTaxonomyEditor);
    private async Task ShowFieldTaxonomyEditor()
    {
        RequireAccount("ADMIN");
        var current = await api.Get("api/fields/tree"); long baseRevision = current.Number("catalogRevision");
        var editor = new RequestEditor(this, "维护领域分类树", $"发布基准目录版本 {baseRevision}。替换整棵分类树，不改写成果原有领域标签；检索按所选目录版本读取树与子领域。旧版仅在明确发布后成为新版本。", true, "明确发布新的分类树") { Width = 820 };
        var version = editor.TextField("查看目录版本（留空读取当前）", "", 20, true);
        var load = new Button { Content = "读取指定版本到编辑区" }; editor.AddField("读取已有树或旧版", load);
        var viewed = new TextBox { IsReadOnly = true, TextWrapping = TextWrapping.Wrap }; editor.AddField("正在编辑的来源版本", viewed);
        var source = editor.TextField("分类来源名称 *", "", 200, true);
        var url = editor.TextField("分类来源页面 *", "", 2048, true);
        var nodes = editor.TextField("全部节点：每行 领域名 | 父领域名（根节点留空；名称内 | 写作 \\|，反斜杠写作 \\\\）", "", 200000, true, true); nodes.Height = 240;
        var reason = editor.TextField("本次替换的核验依据 *", "", 2000, true, true);
        var confirm = new CheckBox { Content = "已核对完整节点、父子关系与来源，确认发布整棵分类树" }; editor.AddField("确认整树替换 *", confirm);
        var status = new TextBox { IsReadOnly = true, TextWrapping = TextWrapping.Wrap }; editor.AddField("版本读取结果", status);
        static string Escape(string value) => value.Replace("\\", "\\\\").Replace("|", "\\|");
        void Fill(JsonNode tree)
        {
            source.Text = tree.Text("sourceName"); url.Text = tree.Text("sourceUrl"); nodes.Text = string.Join(Environment.NewLine, tree["nodes"]!.Items().Select(node => Escape(node.Text("name")) + " | " + Escape(node.Text("parent"))));
            viewed.Text = $"查看目录版本 {tree.Number("catalogRevision")} · 分类树版本 {tree.Number("taxonomyRevision")} · 发布基准仍为 {baseRevision}"; confirm.IsChecked = false;
        }
        Fill(current); bool loading = false; JsonNode? published = null;
        load.Click += async (_, _) =>
        {
            if (loading) return; loading = true; load.IsEnabled = false;
            try
            {
                string selectedVersion = version.Text.Trim(); if (selectedVersion.Length > 0 && (!long.TryParse(selectedVersion, out long parsed) || parsed < 0)) throw new InvalidOperationException("目录版本请输入非负整数。");
                Fill(await api.Get("api/fields/tree" + (selectedVersion.Length > 0 ? "?revision=" + selectedVersion : ""))); status.Text = "已读取；此操作尚未发布任何更改。";
            }
            catch (Exception ex) { status.Text = ex.Message; }
            finally { loading = false; load.IsEnabled = true; }
        };
        editor.SaveAction = async () =>
        {
            if (loading) throw new InvalidOperationException("请等待版本读取结束。");
            if (confirm.IsChecked != true) throw new InvalidOperationException("请明确确认替换整棵分类树。");
            var parsedNodes = new List<object>();
            foreach (string line in nodes.Text.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
            {
                var parts = new List<string>(); var text = new System.Text.StringBuilder(); bool escaped = false;
                foreach (char character in line)
                {
                    if (escaped) { if (character is not ('|' or '\\')) throw new InvalidOperationException("节点名称中的反斜杠后只能接 | 或反斜杠。"); text.Append(character); escaped = false; }
                    else if (character == '\\') escaped = true;
                    else if (character == '|') { parts.Add(text.ToString().Trim()); text.Clear(); }
                    else text.Append(character);
                }
                if (escaped) throw new InvalidOperationException("节点名称末尾的反斜杠需要转义。"); parts.Add(text.ToString().Trim());
                if (parts.Count != 2 || parts[0].Length is < 1 or > 100 || parts[1].Length > 100) throw new InvalidOperationException("每行须为 领域名 | 父领域名；名称最多100字，根节点父领域留空。");
                parsedNodes.Add(new { name = parts[0], parent = parts[1].Length > 0 ? parts[1] : null });
            }
            if (parsedNodes.Count > 500) throw new InvalidOperationException("分类树最多500个节点。");
            published = await api.Post("api/admin/fields/tree", new { baseRevision, sourceName = source.Text.Trim(), sourceUrl = url.Text.Trim(), reason = reason.Text.Trim(), nodes = parsedNodes });
        };
        editor.Closing += (_, e) => { if (loading) e.Cancel = true; };
        if (editor.ShowDialog() == true && published != null) ShowMessage("分类树已发布 · 分类版本 " + published.Number("taxonomyRevision") + "；成果标签与旧目录仍保留。");
    }
}
