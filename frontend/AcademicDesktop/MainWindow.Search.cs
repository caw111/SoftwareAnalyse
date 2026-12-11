using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace AcademicDesktop;

public partial class MainWindow
{
    private int displayedPageSize = 10;
    private string? displayedDataset;
    private string? displayedWorkId;
    private string variantBaseQuery = "";
    private string[] searchVariants = [];
    private double searchListOffset, searchDetailOffset;
    private int SearchPageSize => int.TryParse(SelectedTag(WorkPageSize), out int value) && value is 10 or 20 or 50 or 100 ? value : 10;

    private string Query(bool includePage = true) => SearchQuery(includePage, page, release);
    private string StatisticsQuery() => activeQuery != null && displayedDataset == DataScope ? activeQuery : Query(false);
    private bool SearchCriteriaChanged() => activeQuery == null || displayedPageSize != SearchPageSize ||
        LatestCatalogQuery(activeQuery) != LatestCatalogQuery(Query(false));
    private string SearchQuery(bool includePage, int requestedPage, long? requestedRelease)
    {
        var values = new List<KeyValuePair<string, string>>
        {
            new("dataset", DataScope), new("q", SearchText.Text.Trim()), new("sort", SelectedTag(Sort)),
            new("excludeRetracted", ExcludeRetracted.IsChecked == true ? "true" : "false"), new("size", SearchPageSize.ToString()),
            new("includeDescendants", advancedSearch?.IncludeDescendants == false ? "false" : "true"),
            new("institutionScope", advancedSearch?.InstitutionScope ?? "same_contribution")
        };
        if (variantBaseQuery.Equals(SearchText.Text.Trim(), StringComparison.OrdinalIgnoreCase))
            foreach (string variant in searchVariants) values.Add(new("variant", variant));
        foreach (var (key, basic) in new[] { ("type", SelectedTag(WorkType)), ("institution", SelectedId(InstitutionFilter)), ("scholar", SelectedId(ScholarFilter)), ("field", SelectedId(FieldFilter)) })
            foreach (string selected in advancedSearch == null ? new[] { basic } : advancedSearch.Values.GetValueOrDefault(key, []))
                if (selected.Length > 0) values.Add(new(key, selected));
        if (advancedSearch != null)
            foreach (var item in advancedSearch.Values.Where(item => item.Key is not ("type" or "institution" or "scholar" or "field")))
                foreach (string selected in item.Value) values.Add(new(item.Key, selected));
        foreach (var (key, box) in new[] { ("from", YearFrom), ("to", YearTo) })
            if (!string.IsNullOrWhiteSpace(box.Text))
            {
                if (!int.TryParse(box.Text, out _)) throw new InvalidOperationException("年份请输入四位数字。");
                values.Add(new(key, box.Text.Trim()));
            }
        if (includePage) values.Add(new("page", requestedPage.ToString()));
        if (requestedRelease != null) values.Add(new("revision", requestedRelease.ToString()!));
        return string.Join("&", values.Select(v => Uri.EscapeDataString(v.Key) + "=" + Uri.EscapeDataString(v.Value)));
    }
    private async Task Search(bool reset, int? requestedPage = null, string? fixedQuery = null)
    {
        CaptureSearchPosition();
        int nextPage = reset ? 0 : requestedPage ?? page;
        long? nextRelease = reset ? null : release;
        int nextSize = SearchPageSize;
        string? previousSelection = reset ? null : (WorkList.SelectedItem as WorkVm)?.Id;
        // A failed page/detail request must not replace the last usable result set or its revision.
        string? fixedCriteria = fixedQuery == null ? null : LatestCatalogQuery(fixedQuery) + "&size=" + nextSize;
        string query = fixedCriteria == null ? SearchQuery(true, nextPage, nextRelease) : fixedCriteria + "&page=0";
        var response = await api.Get("api/works?" + query, allowBackground: true);
        if (response.Text("searchStatus") != "")
        {
            if (nextRelease == null) query += "&revision=" + response.Number("revision");
            StatusText.Text = "检索范围较大，正在计算精确结果…";
            for (int attempt = 0; attempt < 60 && response.Text("searchStatus") == "PROCESSING"; attempt++)
            {
                await Task.Delay(TimeSpan.FromSeconds(3));
                response = await api.Get("api/works?" + query, allowBackground: true);
            }
            if (response.Text("searchStatus") != "") throw new InvalidOperationException("宽范围检索暂未完成，请稍后重试。");
        }
        var works = response["items"]!.Items().Select(w => new WorkVm(w)).ToList();
        var selected = works.FirstOrDefault(w => w.Id == previousSelection) ?? works.FirstOrDefault();
        long nextVersion = response.Number("revision");
        if (selected != null) await ShowDetail(selected.Id, nextVersion);
        page = nextPage; total = response.Number("total"); release = nextVersion; displayedPageSize = nextSize; displayedDataset = DataScope;
        activeQuery = fixedCriteria == null ? SearchQuery(false, page, release) : fixedCriteria + "&revision=" + release;
        WorkList.ItemsSource = works; WorkList.SelectedItem = selected;
        ResultSummary.Text = total == 0 ? "没有符合条件的成果 · 可调整筛选条件" : $"找到 {total:N0} 项成果";
        UpdateSearchSuggestions(response);
        AppliedFilterSummary.ToolTip = response["effectiveFilters"]?.ToJsonString(new System.Text.Json.JsonSerializerOptions { WriteIndented = true, Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping }) ?? activeQuery;
        ReleaseText.Text = $"目录版本 {release}  ·  {(DataScope == "demo" ? "含模拟资料" : "真实资料")}";
        PageNumber.Text = $"{page + 1} / {Math.Max(1, (total + displayedPageSize - 1) / displayedPageSize)}";
        PreviousPage.IsEnabled = page > 0;
        NextPage.IsEnabled = (page + 1L) * displayedPageSize < total && (page + 1L) * displayedPageSize <= 10000;
        if (selected == null)
        {
            displayedWorkId = null;
            DetailPanel.Children.Clear(); DetailPanel.Children.Add(Text("当前筛选没有结果", 20, true));
            DetailPanel.Children.Add(Text("条件已保留。清空关键词或调整类型、年份与学者后重试。", 13));
        }
        WorkList.UpdateLayout();
        if (!reset && requestedPage == null) RestoreSearchPosition();
        else { SearchListScroll()?.ScrollToTop(); WorkDetailScroll.ScrollToTop(); CaptureSearchPosition(); }
        if (!recoveringCatalog) ClearCatalogUnavailable();
    }
    private void UpdateSearchSuggestions(JsonNode response)
    {
        SearchSuggestions.Children.Clear();
        string query = response["filters"]?.Text("q") ?? "";
        variantBaseQuery = query;
        searchVariants = response["effectiveFilters"]?["variants"] is JsonArray variants
            ? variants.Items().Select(item => item.GetValue<string>()).ToArray() : [];
        if (searchVariants.Length > 0)
        {
            SearchSuggestions.Children.Add(new TextBlock
            {
                Text = "已加入扩展词 · " + string.Join(" / ", searchVariants),
                MaxWidth = 500, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 8, 0),
                VerticalAlignment = VerticalAlignment.Center
            });
            AddSearchAction("清除扩展", () => ApplySearchVariants(query, []));
        }
        else if (response["searchGlossaryVariants"] is JsonArray glossaryVariants && glossaryVariants.Count > 0)
        {
            var expanded = glossaryVariants.Items().Select(item => item.GetValue<string>()).ToArray();
            AddSearchAction("扩展检索", () => ApplySearchVariants(query, expanded));
        }
        else if (response.Flag("searchAgentEnabled") && query.Length is > 0 and <= 160)
        {
            AddSearchAction("扩展检索", async () =>
            {
                RequireDisplayedQuery(query);
                var plan = await api.Post("api/works/expansions", new { q = query });
                var rewritten = plan["queries"]!.Items().Select(item => item.GetValue<string>()).ToArray();
                if (rewritten.Length == 0) throw new InvalidOperationException("没有可用的扩展词。");
                await ApplySearchVariants(query, rewritten);
            });
        }
        if (response["searchSuggestions"] is JsonArray suggestions)
            foreach (var item in suggestions.Items())
            {
                string suggestion = item.GetValue<string>();
                AddSearchAction(suggestion, async () =>
                {
                    SearchText.Text = suggestion;
                    await ApplySearchVariants(suggestion, []);
                });
            }
        SearchSuggestions.Visibility = SearchSuggestions.Children.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
    }
    private void AddSearchAction(string label, Func<Task> action)
    {
        var button = new Button
        {
            Content = label, Style = (Style)FindResource("Secondary"),
            Margin = new Thickness(0, 0, 6, 0), Padding = new Thickness(8, 2, 8, 2)
        };
        button.Click += async (_, _) => await Run(action);
        SearchSuggestions.Children.Add(button);
    }
    private void RequireDisplayedQuery(string query)
    {
        if (!SearchText.Text.Trim().Equals(query, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("请先提交刚编辑的检索词。");
    }
    private async Task ApplySearchVariants(string query, string[] variants)
    {
        RequireDisplayedQuery(query);
        var previous = (variantBaseQuery, searchVariants);
        variantBaseQuery = query;
        searchVariants = variants;
        try { await Search(false, 0); }
        catch { (variantBaseQuery, searchVariants) = previous; throw; }
    }
    private async Task ResumeSearch()
    {
        if (activeQuery == null || displayedDataset != DataScope) await Search(true);
        else RestoreSearchPosition();
    }
    private async Task SearchChangedCriteria()
    {
        if (SearchCriteriaChanged()) await Search(true);
        else RestoreSearchPosition();
    }
    private static ScrollViewer? FindSearchScroll(DependencyObject element)
    {
        if (element is ScrollViewer viewer) return viewer;
        for (int i = 0; i < VisualTreeHelper.GetChildrenCount(element); i++)
            if (FindSearchScroll(VisualTreeHelper.GetChild(element, i)) is ScrollViewer child) return child;
        return null;
    }
    private ScrollViewer? SearchListScroll() => FindSearchScroll(WorkList);
    private void CaptureSearchPosition()
    {
        if (SearchListScroll() is ScrollViewer viewer) searchListOffset = viewer.VerticalOffset;
        searchDetailOffset = WorkDetailScroll.VerticalOffset;
    }
    private void RestoreSearchPosition()
    {
        WorkList.UpdateLayout(); SearchListScroll()?.ScrollToVerticalOffset(searchListOffset);
        WorkDetailScroll.UpdateLayout(); WorkDetailScroll.ScrollToVerticalOffset(searchDetailOffset);
    }
    private async void SearchClick(object sender, RoutedEventArgs e) => await Run(() => Search(true));
    private async void SearchKey(object sender, KeyEventArgs e) { if (e.Key == Key.Enter) await Run(() => Search(true)); }
    private async void Previous(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        if (SearchCriteriaChanged()) await Search(true);
        else if (page > 0) await Search(false, page - 1);
    });
    private async void Next(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        if (SearchCriteriaChanged()) await Search(true);
        else if ((page + 1L) * displayedPageSize < total && (page + 1L) * displayedPageSize <= 10000) await Search(false, page + 1);
    });
    private async void SearchPageSizeChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!ready || busy || activeQuery == null) return;
        await Run(SearchChangedCriteria);
    }
    private async void ResetSearch(object sender, RoutedEventArgs e)
    {
        ClearAdvancedSearch();
        SearchText.Clear(); YearFrom.Clear(); YearTo.Clear(); WorkType.SelectedIndex = 0; Sort.SelectedIndex = 0;
        ExcludeRetracted.IsChecked = false;
        ScholarFilter.SelectedIndex = 0; InstitutionFilter.SelectedIndex = 0; FieldFilter.SelectedIndex = 0;
        await Run(() => Search(true));
    }
    private async void WorkSelected(object sender, SelectionChangedEventArgs e)
    {
        if (busy || WorkList.SelectedItem is not WorkVm work) return;
        string? previous = displayedWorkId;
        double offset = SearchListScroll()?.VerticalOffset ?? searchListOffset;
        await Run(async () =>
        {
            try { await ShowDetail(work.Id, release); CaptureSearchPosition(); }
            catch
            {
                WorkList.SelectedItem = WorkList.Items.OfType<WorkVm>().FirstOrDefault(w => w.Id == previous);
                SearchListScroll()?.ScrollToVerticalOffset(offset);
                throw;
            }
        });
    }
}
