using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shapes;

namespace AcademicDesktop;

public partial class MainWindow
{
    private sealed record GraphEdge(string Source, string Target, long Weight, string Label);
    private JsonNode? graphSnapshot;
    private string graphRequest = "", graphQuery = "", graphContext = "", graphServer = "";
    private bool graphStale, graphUiReady, graphUserMoved, graphDragging;
    private long graphRevision;
    private readonly List<ScholarVm> graphPeople = [];
    private readonly Dictionary<string, ScholarVm> graphNodes = new(StringComparer.Ordinal);
    private readonly Dictionary<string, Point> graphPoints = new(StringComparer.Ordinal);
    private readonly Dictionary<string, Ellipse> graphDots = new(StringComparer.Ordinal);
    private readonly List<GraphEdge> graphEdges = [];
    private readonly HashSet<string> graphPathNodes = new(StringComparer.Ordinal);
    private readonly HashSet<string> graphPathEdges = new(StringComparer.Ordinal);
    private readonly Canvas graphCanvas = new() { Background = Brushes.Transparent, Width = 300, Height = 250, HorizontalAlignment = HorizontalAlignment.Left, VerticalAlignment = VerticalAlignment.Top };
    private readonly Grid graphViewport = new() { Background = Brushes.White, ClipToBounds = true, Focusable = true };
    private readonly MatrixTransform graphTransform = new();
    private readonly System.Windows.Shapes.Path graphHighlight = new() { Stroke = Brushes.DarkOrange, StrokeThickness = 3, IsHitTestVisible = false };
    private readonly Ellipse graphSelection = new() { Width = 24, Height = 24, Stroke = Brushes.DarkOrange, StrokeThickness = 2, Fill = Brushes.Transparent, IsHitTestVisible = false, Visibility = Visibility.Collapsed };
    private readonly ListBox graphNodeList = new();
    private readonly ListBox graphEdgeList = new();
    private readonly TextBox graphNodeSearch = new() { MaxLength = 100, MinHeight = 28, Padding = new Thickness(8, 4, 8, 4) };
    private readonly TextBlock graphSelectionText = new() { TextWrapping = TextWrapping.Wrap };
    private readonly TextBlock graphFilterText = new() { TextWrapping = TextWrapping.Wrap };
    private GraphEdge? graphSelectedEdge;
    private string? graphSelectedNode;
    private Point graphDragStart, graphDragLast;

    private static string GraphEdgeKey(string a, string b) => string.CompareOrdinal(a, b) < 0 ? a + "\0" + b : b + "\0" + a;
    private static string GraphScopeQuery(string query, long? revision = null)
    {
        var parts = query.Split('&', StringSplitOptions.RemoveEmptyEntries).Where(part =>
        {
            string key = Uri.UnescapeDataString(part.Split('=', 2)[0]);
            return key is not ("page" or "size") && (!revision.HasValue || key != "revision");
        }).ToList();
        if (revision.HasValue) parts.Add("revision=" + revision.Value);
        return string.Join("&", parts);
    }
    private Button GraphButton(string label, string id)
    {
        var button = SecondaryButton(label); button.Margin = new Thickness(0, 0, 8, 6);
        AutomationProperties.SetAutomationId(button, id); AutomationProperties.SetName(button, label); return button;
    }
    private void EnsureGraphUi()
    {
        if (graphUiReady) return; graphUiReady = true;
        void ResizeGraphHost() => GraphHost.Height = Math.Max(0, Math.Min(520, GraphScroll.ActualHeight - GraphHost.Margin.Top - GraphHost.Margin.Bottom));
        GraphScroll.SizeChanged += (_, _) => ResizeGraphHost(); ResizeGraphHost();
        graphNodeList.ItemTemplate = (DataTemplate)FindResource("GraphPersonTemplate");
        graphEdgeList.ItemTemplate = (DataTemplate)FindResource("GraphEdgeTemplate");
        foreach (var list in new[] { graphNodeList, graphEdgeList }) { list.ItemContainerStyle = (Style)FindResource("GraphListItem"); ScrollViewer.SetHorizontalScrollBarVisibility(list, ScrollBarVisibility.Disabled); }
        GraphHost.RowDefinitions.Add(new() { Height = GridLength.Auto });
        GraphHost.RowDefinitions.Add(new() { Height = new GridLength(1, GridUnitType.Star) });
        GraphHost.RowDefinitions.Add(new() { Height = GridLength.Auto });
        var toolbar = new WrapPanel();
        var refresh = GraphButton("刷新共著网络", "Graph-refresh");
        var fit = GraphButton("适配全图", "Graph-fit");
        var zoomIn = GraphButton("放大", "Graph-zoom-in");
        var zoomOut = GraphButton("缩小", "Graph-zoom-out");
        var chooseStart = GraphButton("分页选择起点", "Graph-pick-start");
        var chooseEnd = GraphButton("分页选择终点", "Graph-pick-end");
        foreach (var button in new[] { refresh, fit, zoomIn, zoomOut, chooseStart, chooseEnd }) toolbar.Children.Add(button);
        refresh.Click += async (_, _) => await Run(() => LoadGraphNetwork(true));
        fit.Click += (_, _) => { graphUserMoved = false; FitGraph(); };
        zoomIn.Click += (_, _) => ZoomGraph(1.25, new Point(graphViewport.ActualWidth / 2, graphViewport.ActualHeight / 2));
        zoomOut.Click += (_, _) => ZoomGraph(.8, new Point(graphViewport.ActualWidth / 2, graphViewport.ActualHeight / 2));
        chooseStart.Click += async (_, _) => await Run(() => ShowGraphScholarPicker(GraphStart));
        chooseEnd.Click += async (_, _) => await Run(() => ShowGraphScholarPicker(GraphEnd));
        GraphHost.Children.Add(toolbar);
        var body = new Grid(); body.ColumnDefinitions.Add(new() { Width = new GridLength(3, GridUnitType.Star) }); body.ColumnDefinitions.Add(new() { Width = new GridLength(2, GridUnitType.Star), MinWidth = 260 });
        Grid.SetRow(body, 1); GraphHost.Children.Add(body);
        graphCanvas.RenderTransform = graphTransform; graphViewport.Children.Add(graphCanvas);
        AutomationProperties.SetAutomationId(graphViewport, "Graph-viewport");
        AutomationProperties.SetName(graphViewport, "共著全图，滚轮缩放，拖动平移；聚焦后方向键平移、Home适配，右侧列表选择人物和边");
        graphViewport.KeyDown += (_, e) =>
        {
            if (e.Key == Key.Home) { graphUserMoved = false; FitGraph(); e.Handled = true; return; }
            if (e.Key is not (Key.Left or Key.Right or Key.Up or Key.Down)) return;
            var matrix = graphTransform.Matrix;
            matrix.Translate(e.Key == Key.Left ? -32 : e.Key == Key.Right ? 32 : 0,
                             e.Key == Key.Up ? -32 : e.Key == Key.Down ? 32 : 0);
            graphTransform.Matrix = matrix; graphUserMoved = true; e.Handled = true;
        };
        body.Children.Add(new Border { BorderBrush = Brush("#D9E3E8"), BorderThickness = new Thickness(1), Child = graphViewport });
        var tabs = new TabControl { Margin = new Thickness(10, 0, 0, 0) }; Grid.SetColumn(tabs, 1); body.Children.Add(tabs);
        var people = new DockPanel();
        var search = new StackPanel(); search.Children.Add(Text("姓名或独立ID（在完整节点中查找）", 12));
        AutomationProperties.SetAutomationId(graphNodeSearch, "Graph-node-search"); AutomationProperties.SetName(graphNodeSearch, "图中人物姓名或独立ID");
        search.Children.Add(graphNodeSearch); DockPanel.SetDock(search, Dock.Top); people.Children.Add(search);
        var nodeActions = new WrapPanel { Margin = new Thickness(0, 6, 0, 0) };
        var start = GraphButton("设为起点", "Graph-set-start"); var end = GraphButton("设为终点", "Graph-set-end"); nodeActions.Children.Add(start); nodeActions.Children.Add(end);
        foreach (var action in new[] { start, end }) { action.Padding = new Thickness(8, 4, 8, 4); action.MinHeight = 28; }
        DockPanel.SetDock(nodeActions, Dock.Bottom); people.Children.Add(nodeActions);
        AutomationProperties.SetAutomationId(graphNodeList, "Graph-nodes"); AutomationProperties.SetName(graphNodeList, "完整图节点，方向键选择人物");
        people.Children.Add(graphNodeList); tabs.Items.Add(new TabItem { Header = "人物", Content = people });
        graphNodeSearch.TextChanged += (_, _) => FilterGraphNodes();
        graphNodeList.SelectionChanged += (_, _) => { if (graphNodeList.SelectedItem is ScholarVm person) SelectGraphNode(person.Id); };
        start.Click += (_, _) => { if (graphNodeList.SelectedItem is ScholarVm person) SetGraphEndpoint(GraphStart, person); };
        end.Click += (_, _) => { if (graphNodeList.SelectedItem is ScholarVm person) SetGraphEndpoint(GraphEnd, person); };
        var connections = new DockPanel(); var openEvidence = GraphButton("查看所选边全部证据", "Graph-edge-evidence");
        DockPanel.SetDock(openEvidence, Dock.Bottom); connections.Children.Add(openEvidence);
        AutomationProperties.SetAutomationId(graphEdgeList, "Graph-edges"); AutomationProperties.SetName(graphEdgeList, "全部共著边，包含独立人物ID和共同论文数");
        connections.Children.Add(graphEdgeList); tabs.Items.Add(new TabItem { Header = "共著边", Content = connections });
        graphEdgeList.SelectionChanged += (_, _) => { if (graphEdgeList.SelectedItem is GraphEdge edge) SelectGraphEdge(edge); };
        openEvidence.Click += async (_, _) => await Run(async () => { if (graphEdgeList.SelectedItem is GraphEdge edge) await LoadGraphEvidence(edge, 0); });
        graphEdgeList.KeyDown += async (_, e) => { if (e.Key == Key.Enter && graphEdgeList.SelectedItem is GraphEdge edge) { e.Handled = true; await Run(() => LoadGraphEvidence(edge, 0)); } };
        graphEdgeList.MouseDoubleClick += async (_, _) => { if (graphEdgeList.SelectedItem is GraphEdge edge) await Run(() => LoadGraphEvidence(edge, 0)); };
        var footer = new StackPanel { Margin = new Thickness(0, 7, 0, 0) };
        footer.Children.Add(Text("滚轮缩放、拖动平移；点击人物查看身份，点击连接打开证据。右侧列表支持键盘选择与 Enter。", 11));
        var scopeDetails = new StackPanel(); scopeDetails.Children.Add(graphSelectionText); scopeDetails.Children.Add(graphFilterText);
        var scope = new Expander { Header = "查看当前选择与本图固定筛选条件", Content = new ScrollViewer { Content = scopeDetails, MaxHeight = 100, VerticalScrollBarVisibility = ScrollBarVisibility.Auto } }; footer.Children.Add(scope);
        Grid.SetRow(footer, 2); GraphHost.Children.Add(footer);
        graphViewport.SizeChanged += (_, _) => { if (!graphUserMoved) FitGraph(); };
        graphViewport.MouseWheel += (_, e) => { ZoomGraph(e.Delta > 0 ? 1.2 : 1 / 1.2, e.GetPosition(graphViewport)); e.Handled = true; };
        graphViewport.MouseLeftButtonDown += (_, e) =>
        {
            graphViewport.Focus(); graphDragStart = graphDragLast = e.GetPosition(graphViewport); graphDragging = false; graphViewport.CaptureMouse(); e.Handled = true;
        };
        graphViewport.MouseMove += (_, e) =>
        {
            if (!graphViewport.IsMouseCaptured || e.LeftButton != MouseButtonState.Pressed) return;
            Point point = e.GetPosition(graphViewport);
            if (!graphDragging && (point - graphDragStart).Length > 4) graphDragging = true;
            if (graphDragging) { var matrix = graphTransform.Matrix; matrix.Translate(point.X - graphDragLast.X, point.Y - graphDragLast.Y); graphTransform.Matrix = matrix; graphUserMoved = true; }
            graphDragLast = point;
        };
        graphViewport.MouseLeftButtonUp += async (_, e) =>
        {
            if (!graphViewport.IsMouseCaptured) return;
            bool dragged = graphDragging; graphViewport.ReleaseMouseCapture(); graphDragging = false; e.Handled = true;
            if (!dragged) await Run(() => ClickGraph(e.GetPosition(graphCanvas)));
        };
    }

    private async Task LoadGraphNetwork(bool force = false)
    {
        EnsureGraphUi(); string requested = GraphScopeQuery(StatisticsQuery()), server = api.BaseAddress.AbsoluteUri;
        if (!force && graphSnapshot != null && graphRequest == requested && graphServer == server && !graphStale) return;
        try
        {
            var next = await api.Get("api/graph?" + requested);
            if (next.Flag("limited") || next.Flag("displayTruncated") || (next["graphComplete"] != null && !next.Flag("graphComplete"))) throw new InvalidOperationException("当前网络范围受限，未替换上次成功图；请缩小筛选范围。");
            var nodes = next["nodes"]!.Items().Select(item => new ScholarVm(item)).OrderBy(person => person.Id, StringComparer.Ordinal).ToList();
            var rawEdges = next["edges"]!.Items().ToList();
            if (nodes.Count > 2000 || rawEdges.Count > 10000) throw new InvalidOperationException("当前网络超过2000人或10000边；请缩小范围，不能由截断图判断无路径。");
            var identities = nodes.ToDictionary(person => person.Id, StringComparer.Ordinal);
            var nextEdges = rawEdges.Select(edge =>
            {
                string a = edge.Text("source"), b = edge.Text("target");
                if (!identities.ContainsKey(a) || !identities.ContainsKey(b) || a == b || edge.Number("weight") < 1) throw new InvalidOperationException("共著网络数据不完整；保留上次成功图。");
                return new GraphEdge(a, b, edge.Number("weight"), identities[a].Label + " ↔ " + identities[b].Label + " · " + edge.Number("weight") + " 篇共同论文");
            }).ToList();
            bool sameDataset = graphSnapshot != null && graphServer == server && graphSnapshot.Text("dataset") == next.Text("dataset");
            string oldStart = sameDataset ? SelectedId(GraphStart) : "", oldEnd = sameDataset ? SelectedId(GraphEnd) : "";
            var selectedPeople = sameDataset ? graphPeople.Where(person => person.Id == oldStart || person.Id == oldEnd).ToList() : new List<ScholarVm>();
            graphSnapshot = next; graphRequest = requested; graphServer = server; graphRevision = next.Number("revision"); graphQuery = GraphScopeQuery(requested, graphRevision); graphStale = false;
            graphNodes.Clear(); foreach (var person in nodes) graphNodes[person.Id] = person;
            graphEdges.Clear(); graphEdges.AddRange(nextEdges); graphPeople.Clear(); graphPeople.AddRange(nodes);
            foreach (var person in selectedPeople) if (graphPeople.All(item => item.Id != person.Id)) graphPeople.Add(person);
            GraphStart.ItemsSource = graphPeople.ToList(); GraphEnd.ItemsSource = graphPeople.ToList();
            GraphStart.SelectedValue = graphPeople.Any(person => person.Id == oldStart) ? oldStart : graphPeople.FirstOrDefault()?.Id;
            GraphEnd.SelectedValue = graphPeople.Any(person => person.Id == oldEnd) ? oldEnd : graphPeople.Skip(1).FirstOrDefault()?.Id ?? graphPeople.FirstOrDefault()?.Id;
            graphPathNodes.Clear(); graphPathEdges.Clear(); graphSelectedNode = null; graphSelectedEdge = null;
            GraphPath.Children.Clear(); GraphEvidence.Children.Clear(); graphSelectionText.Text = "选择人物或共著边；不同人物以独立ID区分。";
            var metrics = next["metrics"] ?? next;
            graphContext = $"版本 {graphRevision} · {(next.Text("dataset") == "demo" ? "模拟资料" : "真实资料")} · {nodes.Count:N0} 人 / {graphEdges.Count:N0} 条共著边 · 论文 {metrics.Number("totalPapers"):N0} 篇 · 未识别署名 {metrics.Number("unidentifiedContributions"):N0} 条";
            GraphMessage.Text = graphContext + "。完整图，仅计算当前筛选范围的有效论文共同署名；不能解释为全部学术合作。";
            graphFilterText.Text = string.Join("\n", graphQuery.Split('&').Select(Uri.UnescapeDataString));
            graphEdgeList.ItemsSource = graphEdges.ToList(); FilterGraphNodes(); LayoutGraph(); DrawGraph(); graphUserMoved = false; FitGraph();
        }
        catch (Exception ex) { graphStale = true; MarkGraphFailure("网络未更新", ex); throw; }
    }
    private void MarkGraphFailure(string operation, Exception error)
    {
        GraphMessage.Text = (graphSnapshot == null ? "尚无成功网络。" : "旧结果 · " + graphContext + "。已保留上次成功图、路径和证据。") + operation + "：" + error.Message;
    }
    private void FilterGraphNodes()
    {
        string query = graphNodeSearch.Text.Trim();
        string? previous = (graphNodeList.SelectedItem as ScholarVm)?.Id;
        graphNodeList.ItemsSource = graphNodes.Values.Where(person => query.Length == 0 || person.Label.Contains(query, StringComparison.OrdinalIgnoreCase)).OrderBy(person => person.Id, StringComparer.Ordinal).ToList();
        if (previous != null) graphNodeList.SelectedItem = graphNodeList.Items.OfType<ScholarVm>().FirstOrDefault(person => person.Id == previous);
    }
    private void SetGraphEndpoint(ComboBox target, ScholarVm person)
    {
        string start = SelectedId(GraphStart), end = SelectedId(GraphEnd);
        if (graphPeople.All(item => item.Id != person.Id)) graphPeople.Add(person);
        GraphStart.ItemsSource = graphPeople.ToList(); GraphEnd.ItemsSource = graphPeople.ToList();
        GraphStart.SelectedValue = start; GraphEnd.SelectedValue = end; target.SelectedValue = person.Id;
    }
    private async Task ShowGraphScholarPicker(ComboBox target)
    {
        if (graphSnapshot == null || graphStale || graphServer != api.BaseAddress.AbsoluteUri || graphRequest != GraphScopeQuery(StatisticsQuery())) await LoadGraphNetwork();
        var viewer = new Window { Title = target == GraphStart ? "选择路径起点" : "选择路径终点", Owner = this, Icon = Icon, Width = 760, Height = 560, MaxHeight = SystemParameters.WorkArea.Height - 40, MaxWidth = SystemParameters.WorkArea.Width - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new DockPanel { Margin = new Thickness(20) };
        var header = new StackPanel(); header.Children.Add(Text("按姓名、已确认别名或独立人物ID分页查找；相同姓名须核对独立ID与机构。", 13));
        var search = new TextBox { MaxLength = 80 }; AutomationProperties.SetName(search, "路径学者姓名或独立ID"); AutomationProperties.SetAutomationId(search, "Graph-picker-query"); header.Children.Add(search);
        var find = GraphButton("查找人物", "Graph-picker-find"); header.Children.Add(find); var message = Text("", 12); header.Children.Add(message); DockPanel.SetDock(header, Dock.Top); panel.Children.Add(header);
        var navigation = new WrapPanel(); var previous = GraphButton("上一页", "Graph-picker-previous"); var next = GraphButton("下一页", "Graph-picker-next"); var choose = GraphButton("使用选中人物", "Graph-picker-use");
        foreach (var button in new[] { previous, next, choose }) navigation.Children.Add(button); DockPanel.SetDock(navigation, Dock.Bottom); panel.Children.Add(navigation);
        var candidates = new ListBox { ItemTemplate = (DataTemplate)FindResource("GraphPersonTemplate"), ItemContainerStyle = (Style)FindResource("GraphListItem") }; ScrollViewer.SetHorizontalScrollBarVisibility(candidates, ScrollBarVisibility.Disabled); AutomationProperties.SetName(candidates, "学者分页候选列表，包含姓名独立ID机构"); AutomationProperties.SetAutomationId(candidates, "Graph-picker-people"); panel.Children.Add(candidates); viewer.Content = panel;
        int current = 0; long total = 0; bool running = false; string active = "";
        async Task Search(int requested, bool reset)
        {
            if (running) return; running = true; find.IsEnabled = previous.IsEnabled = next.IsEnabled = choose.IsEnabled = search.IsEnabled = false;
            try
            {
                string criteria = reset ? search.Text.Trim() : active;
                var result = await api.Get($"api/scholars?dataset={graphSnapshot!.Text("dataset")}&revision={graphRevision}&q={Uri.EscapeDataString(criteria)}&page={requested}&size=20");
                candidates.ItemsSource = result["items"]!.Items().Select(person => new ScholarVm(person)).ToList();
                current = requested; active = criteria; total = result.Number("total");
                message.Text = $"版本 {graphRevision} · 共 {total:N0} 人 · 第 {current + 1}/{Math.Max(1, (total + 19) / 20)} 页 · 每页20人";
            }
            catch (Exception ex) { message.Text = "查找未更新，已保留原候选：" + ex.Message; }
            finally { running = false; find.IsEnabled = choose.IsEnabled = search.IsEnabled = true; previous.IsEnabled = current > 0; next.IsEnabled = (current + 1L) * 20 < total && (current + 1L) * 20 < 10000; }
        }
        find.Click += async (_, _) => await Search(0, true); previous.Click += async (_, _) => await Search(current - 1, false); next.Click += async (_, _) => await Search(current + 1, false);
        search.KeyDown += async (_, e) => { if (e.Key == Key.Enter) { e.Handled = true; await Search(0, true); } };
        choose.Click += (_, _) => { if (candidates.SelectedItem is ScholarVm person) { SetGraphEndpoint(target, person); viewer.Close(); } else message.Text = "请明确选择一个人物。"; };
        viewer.Closing += (_, e) => { if (running) e.Cancel = true; };
        await Search(0, true); viewer.ShowDialog();
    }
    private void LayoutGraph()
    {
        graphPoints.Clear();
        var adjacency = graphNodes.Keys.ToDictionary(id => id, _ => new List<string>(), StringComparer.Ordinal);
        foreach (var edge in graphEdges) { adjacency[edge.Source].Add(edge.Target); adjacency[edge.Target].Add(edge.Source); }
        foreach (var neighbors in adjacency.Values) neighbors.Sort(StringComparer.Ordinal);
        var seen = new HashSet<string>(StringComparer.Ordinal); var components = new List<List<string>>();
        foreach (string id in graphNodes.Keys.OrderBy(id => id, StringComparer.Ordinal))
        {
            if (!seen.Add(id)) continue;
            var component = new List<string>(); var queue = new Queue<string>(); queue.Enqueue(id);
            while (queue.Count > 0) { string at = queue.Dequeue(); component.Add(at); foreach (string neighbor in adjacency[at]) if (seen.Add(neighbor)) queue.Enqueue(neighbor); }
            components.Add(component);
        }
        double targetWidth = Math.Max(300, Math.Sqrt(graphNodes.Count) * 65), x = 20, y = 20, rowHeight = 0, width = 300;
        foreach (var component in components)
        {
            double radius = Math.Sqrt(Math.Max(0, component.Count - 1)) * 23, side = radius * 2 + 70;
            if (x > 20 && x + side > targetWidth) { x = 20; y += rowHeight + 20; rowHeight = 0; }
            for (int i = 0; i < component.Count; i++)
            {
                double angle = i * 2.399963229728653, distance = Math.Sqrt(i) * 23;
                graphPoints[component[i]] = new Point(x + side / 2 + Math.Cos(angle) * distance, y + side / 2 + Math.Sin(angle) * distance);
            }
            x += side + 20; rowHeight = Math.Max(rowHeight, side); width = Math.Max(width, x);
        }
        graphCanvas.Width = width; graphCanvas.Height = Math.Max(250, y + rowHeight + 20);
    }

    private StreamGeometry GraphGeometry(IEnumerable<GraphEdge> edges)
    {
        var geometry = new StreamGeometry();
        using (var drawing = geometry.Open())
            foreach (var edge in edges)
                if (graphPoints.TryGetValue(edge.Source, out Point a) && graphPoints.TryGetValue(edge.Target, out Point b)) { drawing.BeginFigure(a, false, false); drawing.LineTo(b, true, false); }
        geometry.Freeze(); return geometry;
    }
    private void DrawGraph()
    {
        graphCanvas.Children.Clear(); graphDots.Clear();
        // One geometry avoids creating 10,000 separately laid-out line controls.
        graphCanvas.Children.Add(new System.Windows.Shapes.Path { Data = GraphGeometry(graphEdges), Stroke = Brush("#BCCED7"), StrokeThickness = 1, IsHitTestVisible = false });
        graphCanvas.Children.Add(graphHighlight);
        foreach (var (id, point) in graphPoints)
        {
            var dot = new Ellipse { Width = 13, Height = 13, Fill = Brush("#268A7D"), Stroke = Brushes.White, StrokeThickness = 1, IsHitTestVisible = false };
            Canvas.SetLeft(dot, point.X - 6.5); Canvas.SetTop(dot, point.Y - 6.5); graphCanvas.Children.Add(dot); graphDots[id] = dot;
        }
        graphCanvas.Children.Add(graphSelection); UpdateGraphHighlights();
    }
    private void UpdateGraphHighlights()
    {
        graphHighlight.Data = GraphGeometry(graphEdges.Where(edge => graphPathEdges.Contains(GraphEdgeKey(edge.Source, edge.Target)) || graphSelectedEdge == edge));
        foreach (var (id, dot) in graphDots) dot.Fill = Brush(graphPathNodes.Contains(id) ? "#D78C22" : "#268A7D");
        graphSelection.Visibility = graphSelectedNode != null && graphPoints.ContainsKey(graphSelectedNode) ? Visibility.Visible : Visibility.Collapsed;
        if (graphSelectedNode != null && graphPoints.TryGetValue(graphSelectedNode, out Point at)) { Canvas.SetLeft(graphSelection, at.X - 12); Canvas.SetTop(graphSelection, at.Y - 12); }
    }
    private void FitGraph()
    {
        if (graphSnapshot == null || graphViewport.ActualWidth <= 1 || graphViewport.ActualHeight <= 1) return;
        double scale = Math.Min(graphViewport.ActualWidth / Math.Max(1, graphCanvas.Width), graphViewport.ActualHeight / Math.Max(1, graphCanvas.Height)) * .93;
        graphTransform.Matrix = new Matrix(scale, 0, 0, scale, (graphViewport.ActualWidth - graphCanvas.Width * scale) / 2, (graphViewport.ActualHeight - graphCanvas.Height * scale) / 2);
    }
    private void ZoomGraph(double factor, Point center)
    {
        double next = graphTransform.Matrix.M11 * factor; if (next is < .015 or > 20) return;
        var matrix = graphTransform.Matrix; matrix.ScaleAt(factor, factor, center.X, center.Y); graphTransform.Matrix = matrix; graphUserMoved = true;
    }
    private void SelectGraphNode(string id)
    {
        if (!graphNodes.TryGetValue(id, out var person)) return;
        graphSelectedNode = id; graphSelectedEdge = null;
        int degree = graphEdges.Count(edge => edge.Source == id || edge.Target == id);
        graphSelectionText.Text = person.Label + $" · 当前范围 {degree} 位共著者。机构为人物展示信息，边依据论文共同署名。";
        UpdateGraphHighlights();
    }
    private void SelectGraphEdge(GraphEdge edge)
    {
        graphSelectedNode = null; graphSelectedEdge = edge; graphSelectionText.Text = edge.Label; UpdateGraphHighlights();
    }
    private async Task ClickGraph(Point point)
    {
        if (graphSnapshot == null) return;
        double tolerance = 9 / Math.Max(.001, graphTransform.Matrix.M11);
        string? node = null; double best = tolerance;
        foreach (var pair in graphPoints) { double distance = (pair.Value - point).Length; if (distance <= best) { best = distance; node = pair.Key; } }
        if (node != null)
        {
            SelectGraphNode(node); graphNodeSearch.Text = "";
            graphNodeList.SelectedItem = graphNodeList.Items.OfType<ScholarVm>().FirstOrDefault(person => person.Id == node);
            if (graphNodeList.SelectedItem != null) graphNodeList.ScrollIntoView(graphNodeList.SelectedItem); return;
        }
        GraphEdge? selected = null; best = 6 / Math.Max(.001, graphTransform.Matrix.M11);
        foreach (var edge in graphEdges)
        {
            Point a = graphPoints[edge.Source], b = graphPoints[edge.Target]; Vector line = b - a;
            double ratio = line.LengthSquared == 0 ? 0 : Math.Clamp(Vector.Multiply(point - a, line) / line.LengthSquared, 0, 1);
            double distance = (point - (a + line * ratio)).Length;
            if (distance < best) { best = distance; selected = edge; }
        }
        if (selected != null) { graphEdgeList.SelectedItem = selected; graphEdgeList.ScrollIntoView(selected); SelectGraphEdge(selected); await LoadGraphEvidence(selected, 0); }
    }
    private async Task FindGraphPath()
    {
        try
        {
            if (graphSnapshot == null || graphStale || graphServer != api.BaseAddress.AbsoluteUri || graphRequest != GraphScopeQuery(StatisticsQuery())) await LoadGraphNetwork();
            string start = SelectedId(GraphStart), end = SelectedId(GraphEnd);
            if (start.Length == 0 || end.Length == 0) throw new InvalidOperationException("请选择两位独立学者，可通过分页选择查找姓名或ID。");
            var result = await api.Get("api/graph/path?start=" + Uri.EscapeDataString(start) + "&end=" + Uri.EscapeDataString(end) + "&" + graphQuery);
            if (result.Number("revision") != graphRevision) throw new InvalidOperationException("路径版本与图不一致，请刷新网络后重试。");
            if (result.Flag("limited")) throw new InvalidOperationException("路径计算范围受限或未完成，不能据此判断当前范围无路径。");
            var nodes = result["nodes"]!.Items().ToList(); var edges = result["edges"]!.Items().ToList();
            if (result.Flag("found") && (nodes.Count != edges.Count + 1 || nodes[0].Text("id") != start || nodes[^1].Text("id") != end || edges.Any(edge => !graphEdges.Any(item => GraphEdgeKey(item.Source, item.Target) == GraphEdgeKey(edge.Text("source"), edge.Text("target"))))))
                throw new InvalidOperationException("路径与完整图不一致，已保留上次成功路径。");
            if (result.Flag("found")) for (int i = 0; i < edges.Count; i++) if (edges[i].Text("source") != nodes[i].Text("id") || edges[i].Text("target") != nodes[i + 1].Text("id")) throw new InvalidOperationException("路径顺序与证据不一致，保留上次结果。");
            graphPathNodes.Clear(); graphPathEdges.Clear(); GraphPath.Children.Clear(); GraphEvidence.Children.Clear();
            if (!result.Flag("found")) { GraphMessage.Text = graphContext + " · 当前范围未找到共著路径。只说明当前数据集及筛选条件。"; UpdateGraphHighlights(); return; }
            foreach (var person in nodes)
            {
                graphPathNodes.Add(person.Text("id"));
                if (GraphPath.Children.Count > 0) GraphPath.Children.Add(Text(" → ", 20, true));
                var card = new StackPanel(); card.Children.Add(Text(person.Text("name"), 16, true)); card.Children.Add(Text(person.Text("id") + "\n" + person.Text("institutionName"), 11));
                GraphPath.Children.Add(new Border { Style = (Style)FindResource("Card"), Margin = new Thickness(0, 0, 0, 8), Child = card });
            }
            foreach (var raw in edges)
            {
                string a = raw.Text("source"), b = raw.Text("target"); graphPathEdges.Add(GraphEdgeKey(a, b));
                var edge = graphEdges.FirstOrDefault(item => GraphEdgeKey(item.Source, item.Target) == GraphEdgeKey(a, b));
                if (edge == null) continue;
                var open = GraphButton($"{a} ↔ {b} · {edge.Weight} 篇，查看全部证据", "Graph-path-edge-" + GraphPath.Children.Count);
                open.Click += async (_, _) => await Run(() => LoadGraphEvidence(edge, 0)); GraphPath.Children.Add(open);
            }
            GraphMessage.Text = graphContext + $" · 最短路径 {result.Number("hops")} 条边。" + (start == end ? "起终点相同，返回0边。" : "") + (result.Flag("multipleShortestPaths") ? "存在多个等长最短路径，按独立人物ID稳定选择其中一条。" : "") + (start == end && !result.Flag("startInGraph") ? "该同一人物未出现在所选论文图中；零边不代表存在共著论文。" : "路径来自同版完整可用图。");
            UpdateGraphHighlights();
        }
        catch (Exception ex) { MarkGraphFailure("路径未更新", ex); throw; }
    }
    private void RequireGraphServer(string server)
    {
        if (server != api.BaseAddress.AbsoluteUri)
            throw new InvalidOperationException("服务器已切换，旧图仅供查看；请先成功刷新当前服务器网络，再查看证据和论文。");
    }
    private async Task LoadGraphEvidence(GraphEdge edge, int requestedPage)
    {
        try
        {
            RequireGraphServer(graphServer);
            var result = await api.Get("api/graph/evidence?source=" + Uri.EscapeDataString(edge.Source) + "&target=" + Uri.EscapeDataString(edge.Target) + "&" + graphQuery + $"&page={requestedPage}&size=20");
            if (result.Number("revision") != graphRevision) throw new InvalidOperationException("证据版本与图不一致，请刷新网络后重试。");
            var papers = result["items"]!.Items().ToList(); long total = result.Number("total"); int current = (int)result.Number("page"); int size = (int)result.Number("size");
            if (size < 1) size = 20;
            var panel = new StackPanel(); panel.Children.Add(Text(edge.Label, 16, true));
            panel.Children.Add(Text($"版本 {graphRevision} · 同版同条件证据 {total:N0} 篇 · 第 {current + 1}/{Math.Max(1, (total + size - 1) / size)} 页", 12));
            foreach (var paper in papers)
            {
                string id = paper.Text("id"), server = graphServer; long revision = graphRevision;
                var open = GraphButton(paper.Text("title") + " · " + paper.Text("year", "年份未知") + " ↗", "Graph-evidence-work-" + id); open.HorizontalContentAlignment = HorizontalAlignment.Left;
                open.Click += async (_, _) => await Run(async () =>
                {
                    try { RequireGraphServer(server); await ShowIndexPublicResult(id, this, revision); }
                    catch (Exception ex) { MarkGraphFailure("同版论文详情未打开", ex); throw; }
                });
                panel.Children.Add(open);
            }
            var controls = new WrapPanel(); var previous = GraphButton("证据上一页", "Graph-evidence-previous"); var next = GraphButton("证据下一页", "Graph-evidence-next");
            previous.IsEnabled = current > 0; next.IsEnabled = (current + 1L) * size < total;
            previous.Click += async (_, _) => await Run(() => LoadGraphEvidence(edge, current - 1)); next.Click += async (_, _) => await Run(() => LoadGraphEvidence(edge, current + 1));
            controls.Children.Add(previous); controls.Children.Add(next); panel.Children.Add(controls);
            GraphEvidence.Children.Clear(); GraphEvidence.Children.Add(new Border { Style = (Style)FindResource("Card"), Child = panel });
            SelectGraphEdge(edge); graphEdgeList.SelectedItem = edge;
        }
        catch (Exception ex) { MarkGraphFailure("证据未更新", ex); throw; }
    }
}
