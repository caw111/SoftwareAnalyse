using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private static string ObservationTime(JsonNode data, string key) => data[key] == null ? "未提供观测时间" : DateTimeOffset.FromUnixTimeMilliseconds(data.Number(key)).ToLocalTime().ToString("yyyy-MM-dd HH:mm");
    private static bool IsPaperBibliographicField(string field) => field is "volume" or "issue" or "pages" or "articleNumber" or "firstPage" or "lastPage" or "pageOrArticleNumber";
    private void AddPaperAccess(Panel panel, JsonNode work, Window owner)
    {
        if (work.Text("type") == "PAPER" && work["details"] is JsonObject bibliography)
        {
            var parts = new List<string>();
            void Part(string label, string key) { string value = bibliography.Text(key); if (!string.IsNullOrWhiteSpace(value)) parts.Add(label + "：" + value); }
            Part("卷", "volume"); Part("期", "issue"); Part("页码", "pages");
            if (string.IsNullOrWhiteSpace(bibliography.Text("pages"))) { Part("起始页", "firstPage"); Part("末页", "lastPage"); }
            Part("文章编号", "articleNumber"); Part("页码或文章编号", "pageOrArticleNumber");
            if (parts.Count > 0)
            {
                panel.Children.Add(Text("出版题录", 14, true)); var summary = Text(string.Join(" · ", parts), 12);
                AutomationProperties.SetAutomationId(summary, "PaperBibliography"); panel.Children.Add(summary);
            }
        }
        if (work["paperAccess"] is not JsonObject data) return;
        panel.Children.Add(Text("论文访问与参考文献", 14, true));
        void Link(string label, string key)
        {
            string url = data.Text(key); if (url == "") return; var button = SecondaryButton(label + " ↗"); button.ToolTip = url; button.Click += (_, _) => OpenLink(url); panel.Children.Add(button);
        }
        Link("DOI 出版社页面", "publisherUrl");
        panel.Children.Add(Text(work["citationCount"] == null ? "引用次数未知" : $"引用 {work.Text("citationCount")} 次 · {work.Text("citationSource", "来源未提供")}", 12));
        panel.Children.Add(Text("引用最近观测：" + ObservationTime(data, "citationCheckedAt"), 11));
        panel.Children.Add(Text("开放状态：" + (data.Text("oaStatus") switch { "OPEN" => "已知开放版本", "NOT_FOUND" => "未发现开放版本", _ => "未知" }), 12));
        panel.Children.Add(Text("OA来源：" + data.Text("oaSource", "未提供") + "\nOA最近观测：" + ObservationTime(data, "oaCheckedAt"), 11));
        Link("OA状态核验来源", "oaEvidenceUrl"); Link("开放版本页面", "oaLandingPage"); Link("开放版本 PDF", "oaPdfUrl");
        if (data.Text("oaLandingPage") == "" && data.Text("oaPdfUrl") == "") panel.Children.Add(Text("未提供可核验的开放地址。", 12));
        var references = SecondaryButton("查看参考文献"); AutomationProperties.SetAutomationId(references, "PaperReferences");
        references.Click += (_, _) => ShowPaperReferences(work, owner); panel.Children.Add(references);
        panel.Children.Add(Text(data.Text("notes"), 10));
    }
    private void ShowPaperReferences(JsonNode work, Window owner)
    {
        var data = work["paperAccess"]!; var viewer = new Window { Title = "论文参考文献", Owner = owner, Icon = Icon, Width = 780, Height = 700, MaxHeight = SystemParameters.WorkArea.Height - 40, WindowStartupLocation = WindowStartupLocation.CenterOwner };
        var panel = new StackPanel { Margin = new Thickness(24) }; panel.Children.Add(Text(work.Text("title"), 19, true));
        var references = data["references"]!.Items().ToList(); string state = data.Text("referencesState");
        panel.Children.Add(Text(state switch { "UNKNOWN" => "来源未提供参考清单，不能解释为没有参考文献。", "KNOWN_EMPTY" => "来源提供的清单为空。", "PARTIAL" => $"本地保留 {references.Count} 条；来源报告 {data.Text("referenceTotal")} 条，可能有截断、去重或无效条目。", _ => $"参考文献 {references.Count} 条" }, 13));
        panel.Children.Add(Text("来源：" + data.Text("referencesSource", "未提供") + "\n最近观测：" + ObservationTime(data, "referencesCheckedAt"), 12));
        string evidenceUrl = data.Text("referencesEvidenceUrl"); if (evidenceUrl != "") { var evidence = SecondaryButton("参考清单来源 ↗"); evidence.Click += (_, _) => OpenLink(evidenceUrl); panel.Children.Add(evidence); }
        foreach (var item in references)
        {
            string label = new[] { item.Text("title"), item["local"]?.Text("title"), item.Text("doi"), item.Text("openAlexId") }.FirstOrDefault(value => !string.IsNullOrWhiteSpace(value)) ?? "未提供题名";
            panel.Children.Add(Text(label, 14, true)); panel.Children.Add(Text(item.Text("citation", "未提供完整引文"), 12));
            var buttons = new WrapPanel(); panel.Children.Add(buttons);
            if (item["local"] is JsonObject local)
            {
                string id = local.Text("id"); var open = SecondaryButton("查看库内参考论文"); AutomationProperties.SetAutomationId(open, "LocalReference:" + id);
                open.Click += async (_, _) => { open.IsEnabled = false; try { await ShowIndexPublicResult(id, viewer, work.Number("revision")); } catch (Exception ex) { MessageBox.Show(viewer, ex.Message, "无法查看参考论文"); } finally { open.IsEnabled = true; } }; buttons.Children.Add(open);
            }
            else panel.Children.Add(Text(item.Text("doi") == "" ? "未提供DOI，保留来源文本。" : "该目录版本尚无同数据集库内记录。", 11));
            string url = item.Text("publisherUrl", item.Text("sourceUrl")); if (url != "") { var publisher = SecondaryButton(item.Text("doi") == "" ? "OpenAlex 来源 ↗" : "DOI 出版社页面 ↗"); publisher.Click += (_, _) => OpenLink(url); buttons.Children.Add(publisher); }
        }
        var back = SecondaryButton("返回"); back.Click += (_, _) => viewer.Close(); panel.Children.Add(back); viewer.Content = new ScrollViewer { Content = panel, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; viewer.ShowDialog();
    }
    private async void DoiResolverClick(object sender, RoutedEventArgs e) => await Run(ShowDoiResolver);
    private Task ShowDoiResolver()
    {
        var editor = new RequestEditor(this, "解析 DOI", "输入DOI或doi.org链接，查找当前资料范围的库内记录并提供出版社入口。", true, "解析 DOI"); var input = editor.TextField("DOI *", "", 500, true); JsonNode? resolved = null;
        editor.SaveAction = async () => resolved = await api.Get("api/papers/resolve?dataset=" + DataScope + "&doi=" + Uri.EscapeDataString(input.Text.Trim())); if (editor.ShowDialog() != true || resolved == null) return Task.CompletedTask;
        var viewer = new Window { Title = "DOI 解析结果", Owner = this, Icon = Icon, Width = 680, Height = 360, WindowStartupLocation = WindowStartupLocation.CenterOwner }; var panel = new StackPanel { Margin = new Thickness(24) };
        panel.Children.Add(Text(resolved.Text("doi"), 18, true)); var publisher = SecondaryButton("DOI 出版社页面 ↗"); publisher.Click += (_, _) => OpenLink(resolved.Text("publisherUrl")); panel.Children.Add(publisher);
        if (resolved["local"] is JsonObject local) { var open = SecondaryButton("查看库内论文：" + local.Text("title")); open.Click += async (_, _) => { open.IsEnabled = false; try { await ShowIndexPublicResult(local.Text("id"), viewer, resolved.Number("revision")); } catch (Exception ex) { MessageBox.Show(viewer, ex.Message); } finally { open.IsEnabled = true; } }; panel.Children.Add(open); }
        else panel.Children.Add(Text("当前资料范围尚未收录；DOI解析入口不代表已验证外站可访问。", 13));
        var close = SecondaryButton("返回"); close.Click += (_, _) => viewer.Close(); panel.Children.Add(close); viewer.Content = panel; viewer.ShowDialog();
        return Task.CompletedTask;
    }
    private Action AddPaperAccessEditor(RequestEditor editor, JsonNode work, bool editable)
    {
        if (work.Text("type") != "PAPER") return () => { };
        var original = work["details"]?["paperAccess"] as JsonObject ?? new JsonObject(); var inputs = new Dictionary<string, TextBox>();
        foreach (var pair in new[] { ("oaSource", "开放状态数据来源"), ("oaEvidenceUrl", "开放状态核验页面"), ("oaLandingPage", "开放版本页面地址（仅已知开放时填写）"), ("oaPdfUrl", "开放版本PDF地址（仅已知开放时填写）"), ("referencesSource", "参考清单来源"), ("referencesEvidenceUrl", "参考清单核验页面") }) inputs[pair.Item1] = editor.TextField(pair.Item2, original.Text(pair.Item1), pair.Item1.EndsWith("Source") ? 200 : 2000, editable);
        var confirmed = new CheckBox { Content = "参考清单已核验（勾选且清单留空表示确认无参考文献）", IsChecked = original["references"] != null, IsEnabled = editable }; editor.AddField("参考清单状态", confirmed);
        var refs = editor.TextField("参考文献（每行 DOI 或 OpenAlex 编号 | 题名 | 引文）", original["references"] is JsonArray list ? string.Join("\n", list.Items().Select(r => r.Text("doi", r.Text("openAlexId")) + " | " + r.Text("title") + " | " + r.Text("citation"))) : "", 14000, editable, true);
        var total = editor.TextField("来源报告参考文献总量（空白按下方条数）", original.Text("referenceTotal"), 7, editable);
        return () =>
        {
            var data = new JsonObject(); foreach (var input in inputs) if (!string.IsNullOrWhiteSpace(input.Value.Text)) data[input.Key] = input.Value.Text.Trim();
            var references = new JsonArray(); foreach (string line in refs.Text.Split('\n', StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries)) { var parts = line.Split('|', 3, StringSplitOptions.TrimEntries); if (parts.Length != 3) throw new InvalidOperationException("参考文献请按 DOI 或 OpenAlex 编号 | 题名 | 引文填写。"); string identifierKey = System.Text.RegularExpressions.Regex.IsMatch(parts[0], @"^W[0-9]{1,30}$") ? "openAlexId" : "doi"; references.Add(new JsonObject { [identifierKey] = parts[0], ["title"] = parts[1], ["citation"] = parts[2] }); }
            if (confirmed.IsChecked == true || references.Count > 0) { data["references"] = references; if (total.Text.Trim() != "" && (!int.TryParse(total.Text, out int value) || value < references.Count)) throw new InvalidOperationException("来源总量须为不小于清单条数的整数。"); data["referenceTotal"] = total.Text.Trim() == "" ? references.Count : int.Parse(total.Text); }
            if (data.Count == 0) work["details"]!.AsObject().Remove("paperAccess"); else work["details"]!["paperAccess"] = data;
        };
    }
}
