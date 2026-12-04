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
        var response = await api.Get("api/works?" + (fixedCriteria == null ? SearchQuery(true, nextPage, nextRelease) : fixedCriteria + "&page=0"));
        var works = response["items"]!.Items().Select(w => new WorkVm(w)).ToList();
        var selected = works.FirstOrDefault(w => w.Id == previousSelection) ?? works.FirstOrDefault();
        long nextVersion = response.Number("revision");
        if (selected != null) await ShowDetail(selected.Id, nextVersion);
        page = nextPage; total = response.Number("total"); release = nextVersion; displayedPageSize = nextSize; displayedDataset = DataScope;
        activeQuery = fixedCriteria == null ? SearchQuery(false, page, release) : fixedCriteria + "&revision=" + release;
        WorkList.ItemsSource = works; WorkList.SelectedItem = selected;
        ResultSummary.Text = total == 0 ? "没有符合条件的成果 · 可调整筛选条件" : $"找到 {total:N0} 项成果";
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
