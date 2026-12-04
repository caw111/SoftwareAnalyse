using System.Globalization;
using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private static T CoreGraphControl<T>(DependencyObject root, string id) where T : FrameworkElement =>
        CoreControls<T>(root).Single(control => AutomationProperties.GetAutomationId(control) == id);
    private static List<Button> CoreGraphPapers(DependencyObject root) => CoreControls<Button>(root)
        .Where(button => AutomationProperties.GetAutomationId(button).StartsWith("Graph-evidence-work-", StringComparison.Ordinal)).ToList();
    private static void CoreGraphCapture(Window window, string name, string output, JsonObject screenshots)
    {
        CoreCapture(window, Path.Combine(Path.GetDirectoryName(output)!, name + ".png")); screenshots[name] = name + ".png";
    }
    private static void CoreGraphKey(FrameworkElement target, Key key)
    {
        var source = PresentationSource.FromVisual(target) ?? throw new InvalidOperationException("共著键盘目标未连接到原生窗口。");
        target.Focus(); target.RaiseEvent(new KeyEventArgs(Keyboard.PrimaryDevice, source, Environment.TickCount, key) { RoutedEvent = Keyboard.KeyDownEvent });
    }
    private static void CoreGraphInside(FrameworkElement child, FrameworkElement clip, string message)
    {
        child.UpdateLayout(); clip.UpdateLayout();
        Rect bounds = child.TransformToAncestor(clip).TransformBounds(new Rect(0, 0, child.ActualWidth, child.ActualHeight));
        AssertSmoke(bounds.Left >= -1 && bounds.Top >= -1 && bounds.Right <= clip.ActualWidth + 1 && bounds.Bottom <= clip.ActualHeight + 1, message + $" 实际边界={bounds}，可见区={clip.ActualWidth:0.0}×{clip.ActualHeight:0.0}");
    }
    private static void CoreGraphIdentityLayout(FrameworkElement container, string id)
    {
        container.UpdateLayout();
        var text = CoreControls<TextBlock>(container).Single(item => Equals(item.Tag, "GraphIdentityId") && item.Text == id);
        AssertSmoke(text.TextWrapping == TextWrapping.Wrap && text.TextTrimming == TextTrimming.None && text.ActualWidth > 0, "人物ID未完整换行显示。");
        var formatted = new FormattedText(id, CultureInfo.CurrentUICulture, text.FlowDirection,
            new Typeface(text.FontFamily, text.FontStyle, text.FontWeight, text.FontStretch), text.FontSize, text.Foreground, VisualTreeHelper.GetDpi(text).PixelsPerDip)
            { MaxTextWidth = Math.Max(1, text.ActualWidth) };
        AssertSmoke(text.ActualHeight + 2 >= formatted.Height, "人物独立ID的换行高度被裁切。");
        CoreGraphInside(text, container, "人物独立ID超出行或选中框边界。");
    }
    private void CoreGraphListIdentity(string id)
    {
        graphNodeList.ScrollIntoView(graphNodeList.SelectedItem); UpdateLayout();
        var row = (ListBoxItem)graphNodeList.ItemContainerGenerator.ContainerFromItem(graphNodeList.SelectedItem);
        CoreGraphIdentityLayout(row, id);
        var text = CoreControls<TextBlock>(row).Single(item => Equals(item.Tag, "GraphIdentityId") && item.Text == id);
        var scroll = CoreControls<ScrollViewer>(graphNodeList).First();
        var clip = CoreControls<ScrollContentPresenter>(scroll).First(presenter => ReferenceEquals(presenter.TemplatedParent, scroll));
        CoreGraphInside(text, clip, "人物独立ID仍被列表可见视口裁切。");
    }
    private async Task CoreVerifyGraphNetwork(ApiClient reviewer, string suffix, string output, JsonObject screenshots)
    {
        AssertSmoke(DataScope == "demo" && ServerEndpoint.IsLocalDemo(ServerAddress.Text), "共著原生验收只允许本机模拟目录。");
        var originalClient = api; var originalAccount = account?.DeepClone(); int originalPage = Pages.SelectedIndex;
        using var anonymous = new ApiClient(ServerAddress.Text);
        string scope = "native-graph-" + suffix, personName = "共著原生同名人物" + suffix[..8];
        string[] people = Enumerable.Range(0, 143).Select(index => "E05-" + suffix + "-" + index.ToString("D3")).ToArray();
        for (int index = 0; index < people.Length; index++)
            await reviewer.Post("api/admin/scholars", new { id = people[index], name = personName, institutionId = "I1", bio = "本机合成共著验收人物，同名须核对独立ID。", simulated = true });
        object Paper(string key, int[] authors, bool capacity = false)
        {
            object[] contributors = authors.Length == 0
                ? new object[] { new { scholarId = (string?)null, name = "来源尚未识别署名", role = "AUTHOR", institutionId = "I1" } }
                : authors.Select(index => (object)new { scholarId = (string?)people[index], name = personName, role = "AUTHOR", institutionId = "I1" }).ToArray();
            return new { type = "PAPER", title = scope + (capacity ? " capacity " : " normal ") + key, date = "2026", doi = "10.5555/native-graph-" + suffix + "-" + key,
                abstractText = "本机合成共著路径与同版证据验收。", venue = "Native graph fixture", oaStatus = "UNKNOWN", simulated = true, sourceKey = scope + "-" + key,
                sourceUrl = "https://example.org/native-graph/" + suffix + "/" + key, contributors, institutionIds = new[] { "I1" }, fields = Array.Empty<string>(), details = new { } };
        }
        var works = new List<object>();
        for (int index = 0; index < 25; index++) works.Add(Paper("pair-" + index.ToString("D2"), new[] { 0, 1 }));
        for (int index = 1; index < 7; index++) works.Add(Paper("chain-" + index, new[] { index, index + 1 }));
        works.Add(Paper("diamond-a", new[] { 0, 8 })); works.Add(Paper("diamond-b", new[] { 8, 2 }));
        works.Add(Paper("isolated-a", new[] { 9 })); works.Add(Paper("isolated-b", new[] { 142 })); works.Add(Paper("unidentified", Array.Empty<int>()));
        await reviewer.Post("api/admin/imports", new { requestKey = "native-graph-normal-" + suffix, sourceName = "NativeGraphAcceptance", works });
        try
        {
            api = anonymous; account = null; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(0); ClearAdvancedSearch();
            SearchText.Text = scope + " normal"; YearFrom.Clear(); YearTo.Clear(); WorkType.SelectedIndex = Sort.SelectedIndex = ScholarFilter.SelectedIndex = InstitutionFilter.SelectedIndex = FieldFilter.SelectedIndex = 0;
            WorkPageSize.SelectedIndex = 0; ExcludeRetracted.IsChecked = false;
            await CoreClick(SearchButton); AssertSmoke(Banner.Visibility != Visibility.Visible && total == 36, "共著夹具没有经原生检索进入最近成功范围：" + BannerText.Text);
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "3")); UpdateLayout();
            AssertSmoke(graphSnapshot != null && !graphStale && graphSnapshot.Flag("graphComplete") && !graphSnapshot.Flag("limited") && !graphSnapshot.Flag("displayTruncated"), "没有显示完整成功网络。");
            AssertSmoke(graphRevision == release && graphNodes.Count == 11 && graphEdges.Count == 9 && graphDots.Count == 11 && graphNodeList.Items.Count == 11 && graphEdgeList.Items.Count == 9,
                "原生图、节点列表、边列表或检索版本不一致。");
            var metrics = graphSnapshot!["metrics"]!;
            AssertSmoke(metrics.Number("totalPapers") == 36 && metrics.Number("isolatedNodes") == 2 && metrics.Number("unidentifiedContributions") == 1 && graphCanvas.ActualWidth > 0,
                "孤点、未识别署名或可见画布缺失。");
            graphNodeSearch.Text = people[142]; AssertSmoke(graphNodeList.Items.OfType<ScholarVm>().Single().Id == people[142], "完整节点没有独立ID查找入口。");
            graphNodeList.SelectedIndex = 0; CoreGraphListIdentity(people[142]);
            await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-set-start")); AssertSmoke(SelectedId(GraphStart) == people[142], "人物列表没有经原生按钮设置起点。"); graphNodeSearch.Clear();
            await CoreGraphPicker(personName, people, output, screenshots); AssertSmoke(SelectedId(GraphStart) == people[142], "超过100人的分页选择没有保存明确独立人物。");
            CoreGraphIdentityLayout(GraphStart, people[142]); CoreGraphIdentityLayout(GraphEnd, SelectedId(GraphEnd));
            graphNodeSearch.Text = people[142]; graphNodeList.SelectedIndex = 0; CoreGraphListIdentity(people[142]); graphNodeSearch.Clear();
            GraphScroll.ScrollToTop(); UpdateLayout(); await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-fit")); Matrix fitted = graphTransform.Matrix;
            await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-zoom-in")); AssertSmoke(graphTransform.Matrix.M11 > fitted.M11, "原生放大按钮无效。");
            await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-zoom-out")); AssertSmoke(Math.Abs(graphTransform.Matrix.M11 - fitted.M11) < .00001, "原生缩小按钮无效。");
            var viewport = CoreGraphControl<Grid>(GraphHost, "Graph-viewport"); Matrix beforePan = graphTransform.Matrix; CoreGraphKey(viewport, Key.Right);
            AssertSmoke(Math.Abs(graphTransform.Matrix.OffsetX - beforePan.OffsetX - 32) < .00001 && graphUserMoved, "方向键没有平移可见网络。");
            CoreGraphKey(viewport, Key.Home); AssertSmoke(graphTransform.Matrix == fitted && !graphUserMoved, "Home没有适配完整网络。");
            GraphScroll.ScrollToTop(); UpdateLayout();
            var graphClip = CoreControls<ScrollContentPresenter>(GraphScroll).Single(presenter => ReferenceEquals(presenter.TemplatedParent, GraphScroll));
            AssertSmoke(graphViewport.ActualHeight >= 80 && graphViewport.ActualWidth >= 100, "共著画布的实际可见视口过小。");
            CoreGraphInside(CoreGraphControl<Button>(GraphHost, "Graph-refresh"), graphClip, "网络刷新工具条滚出了可见区域。");
            CoreGraphInside(CoreGraphControl<Button>(GraphHost, "Graph-pick-end"), graphClip, "人物分页工具条滚出了可见区域。");
            CoreGraphInside(graphViewport, graphClip, "完整图视口被外层滚动区裁切。");
            var toViewport = graphCanvas.TransformToAncestor(graphViewport);
            foreach (var point in graphPoints.Values)
            {
                Rect visible = toViewport.TransformBounds(new Rect(point.X - 6.5, point.Y - 6.5, 13, 13));
                AssertSmoke(visible.Left >= -1 && visible.Top >= -1 && visible.Right <= graphViewport.ActualWidth + 1 && visible.Bottom <= graphViewport.ActualHeight + 1, "适配全图仍有实际节点超出可见视口。");
            }
            CoreGraphCapture(this, "core-graph-complete-network", output, screenshots);
            var pathButton = CoreControls<Button>(this).Single(button => Equals(button.Content, "寻找最短路径"));
            async Task Path(int hops)
            {
                GraphStart.SelectedValue = people[0]; GraphEnd.SelectedValue = people[hops]; await CoreClick(pathButton);
                AssertSmoke(Banner.Visibility != Visibility.Visible && graphPathNodes.Count == hops + 1 && graphPathEdges.Count == hops && GraphMessage.Text.Contains("最短路径 " + hops + " 条边"), "原生路径跳数错误：" + hops + " / " + BannerText.Text);
                AssertSmoke(graphPathNodes.All(id => graphDots[id].Fill.ToString() == "#FFD78C22"), "路径人物没有在画布高亮。");
            }
            GraphStart.SelectedValue = people[0]; GraphEnd.SelectedValue = people[142]; await CoreClick(pathButton);
            AssertSmoke(Banner.Visibility != Visibility.Visible && graphPathNodes.Count == 0 && graphPathEdges.Count == 0 && GraphMessage.Text.Contains("当前范围未找到共著路径"), "孤立人物没有返回仅限当前范围的无路径说明。");
            await Path(0); AssertSmoke(GraphMessage.Text.Contains("起终点相同"), "同一人物未说明零边。"); GraphPath.BringIntoView(); CoreGraphCapture(this, "core-graph-zero-hop", output, screenshots);
            await Path(2); AssertSmoke(GraphMessage.Text.Contains("多个等长最短路径") && graphPathNodes.SetEquals(new[] { people[0], people[1], people[2] }), "等长路径没有按独立ID稳定选择。"); GraphPath.BringIntoView(); CoreGraphCapture(this, "core-graph-equal-paths", output, screenshots);
            await Path(6); GraphPath.BringIntoView(); CoreGraphCapture(this, "core-graph-six-hop-path", output, screenshots); await Path(7); AssertSmoke(graphHighlight.Data is StreamGeometry highlighted && !highlighted.IsEmpty(), "七边路径未画出连接高亮。");
            GraphPath.BringIntoView(); CoreGraphCapture(this, "core-graph-seven-hop-path", output, screenshots);
            CoreControls<TabControl>(GraphHost).Single().SelectedIndex = 1; UpdateLayout();
            var pair = graphEdgeList.Items.OfType<GraphEdge>().Single(edge => GraphEdgeKey(edge.Source, edge.Target) == GraphEdgeKey(people[0], people[1]));
            AssertSmoke(pair.Weight == 25, "同一对人物25篇不同论文没有形成正确边权。"); graphEdgeList.SelectedItem = pair;
            busy = false; CoreGraphKey(graphEdgeList, Key.Enter); await CoreSearchIdle();
            var firstPage = CoreGraphPapers(GraphEvidence); AssertSmoke(firstPage.Count == 20 && !CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-previous").IsEnabled && CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-next").IsEnabled, "Enter没有打开20条同版证据首页。");
            var firstIds = firstPage.Select(AutomationProperties.GetAutomationId).ToHashSet();
            await CoreClick(CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-next")); var secondPage = CoreGraphPapers(GraphEvidence);
            AssertSmoke(secondPage.Count == 5 && secondPage.All(button => !firstIds.Contains(AutomationProperties.GetAutomationId(button))) && CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-previous").IsEnabled && !CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-next").IsEnabled,
                "25条证据没有正确分页或相邻页重复。");
            await CoreClick(CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-previous")); AssertSmoke(CoreGraphPapers(GraphEvidence).Select(AutomationProperties.GetAutomationId).ToHashSet().SetEquals(firstIds), "证据返回首页改变了固定版本或排序。");
            await CoreClick(CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-next")); GraphEvidence.BringIntoView(); UpdateLayout();
            AssertSmoke(CoreControls<TextBlock>(GraphEvidence).Any(text => text.Text.Contains("25 篇") && text.Text.Contains("第 2/2 页") && text.Text.Contains("版本 " + graphRevision)), "证据页没有声明版本、总数及页码。");
            CoreGraphCapture(this, "core-graph-evidence-page-two", output, screenshots);
            await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-zoom-in")); CoreGraphKey(viewport, Key.Down);
            var snapshot = graphSnapshot; long revision = graphRevision; string pinnedQuery = graphQuery, start = SelectedId(GraphStart), end = SelectedId(GraphEnd); Matrix transform = graphTransform.Matrix;
            var canvasItems = graphCanvas.Children.Cast<UIElement>().ToArray(); var pathItems = GraphPath.Children.Cast<UIElement>().ToArray(); var evidenceItems = GraphEvidence.Children.Cast<UIElement>().ToArray();
            var evidenceIds = CoreGraphPapers(GraphEvidence).Select(AutomationProperties.GetAutomationId).ToArray();
            void AssertPreserved(string action)
            {
                AssertSmoke(ReferenceEquals(snapshot, graphSnapshot) && graphRevision == revision && graphQuery == pinnedQuery && graphTransform.Matrix == transform && SelectedId(GraphStart) == start && SelectedId(GraphEnd) == end,
                    action + "丢失图、版本、固定条件、缩放平移或起终点。");
                AssertSmoke(graphCanvas.Children.Cast<UIElement>().SequenceEqual(canvasItems) && GraphPath.Children.Cast<UIElement>().SequenceEqual(pathItems) && GraphEvidence.Children.Cast<UIElement>().SequenceEqual(evidenceItems)
                    && CoreGraphPapers(GraphEvidence).Select(AutomationProperties.GetAutomationId).SequenceEqual(evidenceIds), action + "替换了旧画布、路径或证据第二页。");
            }
            var openPaper = CoreGraphPapers(GraphEvidence).First(); string workId = AutomationProperties.GetAutomationId(openPaper)["Graph-evidence-work-".Length..];
            var oldPaper = await anonymous.Get($"api/works/{workId}?revision={revision}"); var currentPaper = await reviewer.Get("api/works/" + workId);
            await reviewer.Post("api/admin/works/" + workId + "/lifecycle", new { requestKey = "native-graph-retract-" + suffix, baseRevision = currentPaper.Number("contentRevision"), action = "RETRACT", reason = "合成论文当前版变更，原生证据弹窗必须保持历史版本。", evidenceUrl = "https://example.org/native-graph/retract/" + suffix });
            AssertSmoke((await anonymous.Get("api/works/" + workId)).Text("lifecycleState") == "RETRACTED" && (await anonymous.Get($"api/works/{workId}?revision={revision}")).Text("lifecycleState") == "ACTIVE", "同版验收没有真实制造新旧成果差异。");
            await CoreGraphModal("公开成果详情", openPaper, (viewer, stage) =>
            {
                AssertSmoke(CoreControls<TextBlock>(viewer).Any(text => text.Text == oldPaper.Text("title")) && !CoreControls<TextBlock>(viewer).Any(text => text.Text.StartsWith("已撤稿 / 已失效", StringComparison.Ordinal)), "证据打开了新版成果，未沿用图的固定版本。");
                CoreGraphCapture(viewer, "core-graph-versioned-paper", output, screenshots);
                CoreControls<Button>(viewer).Single(button => Equals(button.Content, "返回")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 100;
            });
            AssertSmoke(Pages.SelectedIndex == 3 && Application.Current.Windows.OfType<Window>().All(window => window.Title != "公开成果详情" || !window.IsVisible), "同版论文未通过原生返回按钮关闭。"); AssertPreserved("同版论文返回");
            await reviewer.Post("api/admin/imports", new { requestKey = "native-graph-capacity-" + suffix, sourceName = "NativeGraphCapacity", works = new[] { Paper("wide", Enumerable.Range(0, 143).ToArray(), true) } });
            bool actualLimit = false;
            try { await anonymous.Get("api/graph?dataset=demo&q=" + Uri.EscapeDataString(scope + " capacity")); }
            catch (ApiFailure ex) when (ex.Status == 422) { actualLimit = true; }
            AssertSmoke(actualLimit, "143署名没有由真实后端产生10153边的422范围限制。");
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "0")); SearchText.Text = scope + " capacity"; await CoreClick(SearchButton);
            AssertSmoke(total == 1 && release > revision && Banner.Visibility != Visibility.Visible, "容量范围没有通过原生检索成为最近成功条件。");
            await CoreClick(Navigation.Children.OfType<Button>().Single(button => button.Tag?.ToString() == "3"));
            AssertSmoke(Banner.Visibility == Visibility.Visible && BannerText.Text.Contains("10,000") && graphStale && GraphMessage.Text.Contains("旧结果"), "原生网络没有显示实际422及旧结果状态。"); AssertPreserved("后端422");
            await CoreClick(CoreGraphControl<Button>(GraphHost, "Graph-refresh")); AssertPreserved("422后再次刷新");
            GraphEvidence.BringIntoView(); CoreGraphCapture(this, "core-graph-limit-retains-result", output, screenshots);
            using (var unrelated = new ApiClient("http://127.0.0.1:18089"))
            {
                api = unrelated;
                try
                {
                    await CoreClick(CoreGraphPapers(GraphEvidence).First()); AssertSmoke(BannerText.Text.Contains("服务器已切换"), "旧图论文没有在请求前拒绝不同服务器。"); AssertPreserved("切换服务器打开旧论文");
                    await CoreClick(CoreGraphControl<Button>(GraphEvidence, "Graph-evidence-previous")); AssertSmoke(BannerText.Text.Contains("服务器已切换"), "旧图证据分页没有在请求前拒绝不同服务器。"); AssertPreserved("切换服务器读取旧证据");
                    CoreGraphCapture(this, "core-graph-server-switch-retains-result", output, screenshots);
                }
                finally { api = anonymous; }
            }
        }
        catch
        {
            GraphScroll.ScrollToTop(); UpdateLayout(); CoreGraphCapture(this, "core-graph-failure", output, screenshots); throw;
        }
        finally
        {
            api = originalClient; account = originalAccount; activeQuery = null; release = null; page = 0; graphStale = true;
            ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); if (CanAccessPage(originalPage)) SwitchPage(originalPage); busy = true;
        }
    }
    private async Task CoreGraphPicker(string personName, string[] people, string output, JsonObject screenshots)
    {
        int selectedPage = 0;
        await CoreGraphModal("选择路径起点", CoreGraphControl<Button>(GraphHost, "Graph-pick-start"), (viewer, stage) =>
        {
            var find = CoreGraphControl<Button>(viewer, "Graph-picker-find");
            if (!find.IsEnabled) return stage;
            if (stage == 0)
            {
                CoreGraphControl<TextBox>(viewer, "Graph-picker-query").Text = personName;
                find.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 1;
            }
            var candidates = CoreGraphControl<ListBox>(viewer, "Graph-picker-people");
            if (stage == 1)
            {
                var rows = candidates.Items.OfType<ScholarVm>().ToList();
                AssertSmoke(rows.Count == 20 && rows.All(person => person.Name == personName) && rows[0].Id == people[selectedPage * 20], "同名人物分页重复、顺序错误或混入其他独立人物。");
                if (selectedPage < 5)
                {
                    var next = CoreGraphControl<Button>(viewer, "Graph-picker-next"); AssertSmoke(next.IsEnabled, "起止选择被限制在前100人。");
                    selectedPage++; next.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return stage;
                }
                AssertSmoke(rows[0].Id == people[100], "第六页没有到达100人之后。"); CoreGraphCapture(viewer, "core-graph-picker-sixth-page", output, screenshots);
                CoreGraphControl<TextBox>(viewer, "Graph-picker-query").Text = people[142]; find.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 2;
            }
            AssertSmoke(candidates.Items.OfType<ScholarVm>().Single().Id == people[142], "独立ID搜索没有找到第143名同名人物。");
            candidates.SelectedIndex = 0; CoreGraphControl<Button>(viewer, "Graph-picker-use").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return 100;
        });
    }
    private async Task CoreGraphModal(string title, Button entry, Func<Window, int, int> step)
    {
        Exception? failure = null; int stage = 0; bool visited = false; DateTime deadline = DateTime.UtcNow.AddSeconds(40);
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            Window? viewer = null;
            try
            {
                viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(window => window.Title == title && window.IsVisible && window.IsLoaded);
                if (failure != null) { viewer?.Close(); if (viewer != null && !viewer.IsVisible) timer.Stop(); return; }
                if (DateTime.UtcNow > deadline) throw new TimeoutException("共著原生窗口操作超时：" + title + " / " + stage);
                if (viewer == null) return;
                visited = true; viewer.UpdateLayout(); stage = step(viewer, stage); if (stage >= 100) timer.Stop();
            }
            catch (Exception ex) { failure = ex; viewer?.Close(); if (viewer != null && !viewer.IsVisible) timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(entry); } finally { timer.Stop(); }
        if (failure != null) throw failure;
        AssertSmoke(visited && stage >= 100 && Banner.Visibility != Visibility.Visible, "共著窗口没有完成真实控件流程：" + title + " / " + BannerText.Text);
    }
}
