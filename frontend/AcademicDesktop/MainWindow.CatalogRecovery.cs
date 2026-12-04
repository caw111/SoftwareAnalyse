using System.Windows;

namespace AcademicDesktop;

public partial class MainWindow
{
    private string? expiredCatalogQuery, expiredCatalogServer;
    private bool recoveringCatalog;
    private static string LatestCatalogQuery(string query) => string.Join("&", query.Split('&', StringSplitOptions.RemoveEmptyEntries).Where(part =>
        Uri.UnescapeDataString(part.Split('=', 2)[0]) is not ("revision" or "page" or "size")));
    private bool MarkCatalogUnavailable(Exception error, string? failedQuery = null)
    {
        if (error is not ApiFailure { Status: 410, Code: "RELEASE_UNAVAILABLE" } || !CanAccessPage(0)) return false;
        if (failedQuery != null || expiredCatalogQuery == null)
        {
            expiredCatalogQuery = failedQuery ?? (Pages.SelectedIndex == 3 && graphSnapshot != null ? graphQuery : StatisticsQuery());
            expiredCatalogServer = api.BaseAddress.AbsoluteUri;
        }
        if (release != null && Pages.SelectedIndex is 0 or 2) ReleaseText.Text = $"旧结果 · 目录版本 {release} 已不可用 · 筛选与位置已保留";
        if (Pages.SelectedIndex == 0) PreviousPage.IsEnabled = NextPage.IsEnabled = false;
        if (Pages.SelectedIndex == 2 && !StatsContext.Text.StartsWith("旧结果", StringComparison.Ordinal)) StatsContext.Text = "旧结果 · " + StatsContext.Text;
        if (Pages.SelectedIndex == 3)
        {
            graphStale = true;
            if (!GraphMessage.Text.StartsWith("旧结果", StringComparison.Ordinal)) GraphMessage.Text = "旧结果 · " + GraphMessage.Text;
        }
        ShowMessage("目录版本已过期或不可用。已保留原结果、完整生效条件与当前输入；点击下方按钮后，才按最新目录从第一页重新查询。");
        RefreshCatalogButton.Visibility = Visibility.Visible;
        return true;
    }
    private void ClearCatalogUnavailable()
    {
        expiredCatalogQuery = expiredCatalogServer = null;
        RefreshCatalogButton.Visibility = Visibility.Collapsed;
        Banner.Visibility = Visibility.Collapsed;
    }
    private async void RefreshExpiredCatalogClick(object sender, RoutedEventArgs e) => await Run(RefreshExpiredCatalog);
    private async Task RefreshExpiredCatalog()
    {
        if (expiredCatalogQuery == null) return;
        if (expiredCatalogServer != api.BaseAddress.AbsoluteUri) throw new InvalidOperationException("服务器已切换，请在当前服务器明确重新检索；旧结果和输入仍保留。");
        string criteria = expiredCatalogQuery; int target = Pages.SelectedIndex;
        recoveringCatalog = true;
        try
        {
            await Search(true, fixedQuery: criteria);
            if (target == 2) await LoadStats();
            else if (target == 3) await LoadGraphNetwork(true);
            else if (target == 1) await LoadScholars();
            ClearCatalogUnavailable();
        }
        finally { recoveringCatalog = false; }
    }
}
