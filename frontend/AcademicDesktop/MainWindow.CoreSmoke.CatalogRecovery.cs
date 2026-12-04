using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyCatalogRecovery(string output, JsonObject screenshots)
    {
        var originalClient = api; var originalAccount = account?.DeepClone(); int originalPage = Pages.SelectedIndex;
        using var anonymous = new ApiClient(ServerAddress.Text);
        try
        {
            api = anonymous; account = null; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(0);
            ClearAdvancedSearch(); SearchText.Clear(); YearFrom.Clear(); YearTo.Clear(); WorkType.SelectedIndex = Sort.SelectedIndex = 0;
            InstitutionFilter.SelectedIndex = ScholarFilter.SelectedIndex = FieldFilter.SelectedIndex = 0; ExcludeRetracted.IsChecked = false; WorkPageSize.SelectedIndex = 0;
            await Search(true); await CoreClick(NextPage); AssertSmoke(page == 1 && total > 20, "版本恢复验收需要两页以上的模拟目录。");
            string fixedScope = LatestCatalogQuery(activeQuery!); long goodRevision = release!.Value;
            var rows = WorkList.ItemsSource; var detail = DetailPanel.Children.Cast<UIElement>().ToArray(); int oldPage = page;
            // The real API shares RELEASE_UNAVAILABLE for absent and expired revisions; backend tests expire actual history.
            release = -1; activeQuery = fixedScope + "&size=10&revision=-1";
            bool decoded = false;
            try { await anonymous.Get("api/works?" + activeQuery); }
            catch (ApiFailure ex) { decoded = ex.Status == 410 && ex.Code == "RELEASE_UNAVAILABLE"; }
            AssertSmoke(decoded, "ApiClient没有保留真实410响应的业务错误码。");
            await CoreClick(NextPage);
            AssertSmoke(page == oldPage && release == -1 && ReferenceEquals(rows, WorkList.ItemsSource) && DetailPanel.Children.Cast<UIElement>().SequenceEqual(detail), "过期分页替换了原结果或静默换版。");
            AssertSmoke(RefreshCatalogButton.Visibility == Visibility.Visible && BannerText.Text.Contains("版本已过期或不可用") && ReleaseText.Text.StartsWith("旧结果") && !NextPage.IsEnabled && !PreviousPage.IsEnabled, "旧分页没有明确提示及恢复入口。");
            CoreGraphCapture(this, "core-catalog-expired-pagination", output, screenshots);
            string selected = ((WorkVm)WorkList.SelectedItem).Id;
            busy = false; WorkList.SelectedIndex = WorkList.SelectedIndex == 0 ? 1 : 0; await CoreSearchIdle();
            AssertSmoke(((WorkVm)WorkList.SelectedItem).Id == selected && DetailPanel.Children.Cast<UIElement>().SequenceEqual(detail) && release == -1, "旧版详情失败没有恢复原选中项及详情。");
            SearchText.Text = "版本恢复时仍保留的未提交输入";
            await CoreClick(RefreshCatalogButton);
            AssertSmoke(page == 0 && release >= goodRevision && ReferenceEquals(rows, WorkList.ItemsSource) == false && LatestCatalogQuery(activeQuery!) == fixedScope && SearchText.Text == "版本恢复时仍保留的未提交输入", "显式重查没有沿用完整生效条件、首页或保留当前输入。");
            AssertSmoke(RefreshCatalogButton.Visibility == Visibility.Collapsed && Banner.Visibility == Visibility.Collapsed, "成功重查后仍显示过期状态。");
            CoreGraphCapture(this, "core-catalog-latest-search", output, screenshots);
            long? recoveredRevision = release;
            string draft = SearchText.Text; SearchText.Clear();
            await CoreClick(NextPage);
            AssertSmoke(page == 1 && release == recoveredRevision, "恢复后的相同条件翻页没有沿用固定版本。");
            await CoreClick(PreviousPage); SearchText.Text = draft;
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "2"));
            var metrics = MetricCards.Children.Cast<UIElement>().ToArray(); release = -1; activeQuery = fixedScope + "&size=10&revision=-1";
            await CoreClick(CoreControls<Button>(this).Single(button => button.IsVisible && Equals(button.Content, "刷新统计")));
            AssertSmoke(StatsContext.Text.StartsWith("旧结果") && MetricCards.Children.Cast<UIElement>().SequenceEqual(metrics) && RefreshCatalogButton.Visibility == Visibility.Visible, "统计410清空旧图或缺少旧结果说明。");
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "0"));
            AssertSmoke(release == -1 && page == 0 && RefreshCatalogButton.Visibility == Visibility.Visible, "详情/页面返回静默换版或隐藏恢复入口。");
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "2"));
            await CoreClick(RefreshCatalogButton);
            AssertSmoke(Pages.SelectedIndex == 2 && release >= goodRevision && !StatsContext.Text.StartsWith("旧结果") && SearchText.Text == "版本恢复时仍保留的未提交输入", "显式恢复没有刷新当前统计页或丢失未提交输入。");
            CoreGraphCapture(this, "core-catalog-latest-statistics", output, screenshots);
            var papers = (await anonymous.Get("api/works?dataset=demo&type=PAPER&size=100"))["items"];
            var pairPaper = papers!.Items().First(paper => paper.Text("doi") != "" && paper["contributors"]!.Items().Where(person => person.Text("scholarId") != "").Select(person => person.Text("scholarId")).Distinct().Count() == 2);
            SwitchPage(0); SearchText.Text = pairPaper.Text("doi"); WorkType.SelectedIndex = 1; await Search(true);
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "3"));
            CoreControls<TabControl>(GraphHost).Single().SelectedIndex = 1; graphEdgeList.SelectedIndex = 0;
            await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-edge-evidence"));
            var oldGraph = graphSnapshot; var canvas = graphCanvas.Children.Cast<UIElement>().ToArray(); var evidence = GraphEvidence.Children.Cast<UIElement>().ToArray();
            graphQuery = LatestCatalogQuery(graphQuery) + "&revision=-1";
            await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-edge-evidence"));
            AssertSmoke(ReferenceEquals(oldGraph, graphSnapshot) && graphCanvas.Children.Cast<UIElement>().SequenceEqual(canvas) && GraphEvidence.Children.Cast<UIElement>().SequenceEqual(evidence) && graphStale && GraphMessage.Text.StartsWith("旧结果") && RefreshCatalogButton.Visibility == Visibility.Visible, "图证据410没有保留完整旧图及证据。");
            GraphScroll.ScrollToTop(); CoreGraphCapture(this, "core-catalog-expired-network", output, screenshots);
            await CoreClick(RefreshCatalogButton);
            AssertSmoke(Pages.SelectedIndex == 3 && !ReferenceEquals(oldGraph, graphSnapshot) && !graphStale && graphRevision == release && !GraphMessage.Text.StartsWith("旧结果") && RefreshCatalogButton.Visibility == Visibility.Collapsed, "显式恢复没有按最新目录重新加载完整图。");
            CoreControls<TabControl>(GraphHost).Single().SelectedIndex = 1; graphEdgeList.SelectedIndex = 0; await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-edge-evidence"));
            var restoredGraph = graphSnapshot; string restoredQuery = graphQuery;
            await CoreGraphModal("公开成果详情", CoreGraphPapers(GraphEvidence).First(), (viewer, stage) => { CoreControls<Button>(viewer).Single(button => Equals(button.Content, "返回")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 100; });
            AssertSmoke(Pages.SelectedIndex == 3 && ReferenceEquals(restoredGraph, graphSnapshot) && graphQuery == restoredQuery && graphRevision == release, "重查后的详情返回改变了图与固定版本。");
            AssertSmoke(!MarkCatalogUnavailable(new ApiFailure(410, "该成果已软删除", "WORK_REMOVED")) && RefreshCatalogButton.Visibility == Visibility.Collapsed, "成果软删除被错误当成目录过期。");
            CoreGraphCapture(this, "core-catalog-latest-network-return", output, screenshots);
        }
        finally
        {
            api = originalClient; account = originalAccount; ClearCatalogUnavailable(); activeQuery = null; release = null; page = 0; graphStale = true;
            ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); if (CanAccessPage(originalPage)) SwitchPage(originalPage); busy = true;
        }
    }
}
