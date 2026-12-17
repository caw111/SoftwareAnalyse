using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private static IEnumerable<T> CoreControls<T>(DependencyObject node) where T : DependencyObject
    {
        if (node is T found) yield return found;
        for (int i = 0; i < VisualTreeHelper.GetChildrenCount(node); i++)
            foreach (var child in CoreControls<T>(VisualTreeHelper.GetChild(node, i))) yield return child;
    }
    private async Task CoreClick(Button button)
    {
        AssertSmoke(button.IsEnabled, "业务按钮被禁用：" + button.Content);
        busy = false;
        button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        DateTime deadline = DateTime.UtcNow.AddSeconds(60);
        while (busy)
        {
            if (DateTime.UtcNow > deadline) throw new TimeoutException("业务操作没有完成：" + button.Content);
            await Task.Delay(100);
        }
        busy = true;
    }
    private static void CoreCapture(Window window, string path)
    {
        window.UpdateLayout();
        var content = window;
        AssertSmoke(content.ActualWidth > 100 && content.ActualHeight > 100, "业务窗口未完成可见布局。");
        var image = new RenderTargetBitmap(Math.Max(1, (int)Math.Ceiling(content.ActualWidth)), Math.Max(1, (int)Math.Ceiling(content.ActualHeight)), 96, 96, PixelFormats.Pbgra32);
        var background = new DrawingVisual();
        using (var drawing = background.RenderOpen())
        {
            var bounds = new Rect(0, 0, content.ActualWidth, content.ActualHeight);
            drawing.DrawRectangle(window.Background ?? Brushes.White, null, bounds);
            // Render the content's local bounds; its window margin must not shift and clip the right/bottom edges.
            drawing.DrawRectangle(new VisualBrush(content) { ViewboxUnits = BrushMappingMode.Absolute, Viewbox = bounds, Stretch = Stretch.Fill }, null, bounds);
        }
        image.Render(background);
        var encoder = new PngBitmapEncoder(); encoder.Frames.Add(BitmapFrame.Create(image));
        using var file = File.Create(path); encoder.Save(file);
    }
    private async Task CoreFillRequest(string entry, Action<RequestEditor> fill, string output, string picture, JsonObject screenshots)
    {
        Exception? failure = null; bool submitted = false;
        DateTime deadline = DateTime.UtcNow.AddSeconds(40);
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(item => item.IsVisible && item.IsLoaded);
            if (DateTime.UtcNow > deadline) { failure = new TimeoutException("申请表单操作未完成：" + entry); editor?.Close(); timer.Stop(); return; }
            if (editor == null) return;
            try
            {
                editor.UpdateLayout();
                if (submitted)
                {
                    if (editor.Title == "反馈已受理") { CoreCapture(editor, Path.Combine(Path.GetDirectoryName(output)!, "core-feedback-receipt.png")); screenshots["feedbackReceipt"] = "core-feedback-receipt.png"; editor.Close(); return; }
                    var error = CoreControls<TextBlock>(editor).FirstOrDefault(item => AutomationProperties.GetAutomationId(item) == "RequestError");
                    if (error?.Text.Length > 0) throw new InvalidOperationException(error.Text);
                    return;
                }
                fill(editor);
                var scroll = CoreControls<ScrollViewer>(editor).First(); scroll.ScrollToTop(); editor.UpdateLayout();
                string directory = Path.GetDirectoryName(output)!;
                CoreCapture(editor, Path.Combine(directory, picture + "-top.png")); screenshots[picture + "Top"] = picture + "-top.png";
                scroll.ScrollToEnd(); editor.UpdateLayout();
                CoreCapture(editor, Path.Combine(directory, picture + "-bottom.png")); screenshots[picture + "Bottom"] = picture + "-bottom.png";
                submitted = true;
                CoreControls<Button>(editor).Single(item => AutomationProperties.GetAutomationId(item) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            }
            catch (Exception ex) { failure = ex; editor.Close(); timer.Stop(); }
        };
        timer.Start();
        try { await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, entry))); }
        finally { timer.Stop(); }
        if (failure != null) throw failure;
        AssertSmoke(submitted, "申请表单没有保存：" + BannerText.Text);
    }
    private async Task CoreInspectHistory(string previousId, string output, JsonObject screenshots)
    {
        Exception? failure = null; bool clicked = false, inspected = false;
        DateTime deadline = DateTime.UtcNow.AddSeconds(30);
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(item => item.Title == "申请材料与历史" && item.IsVisible);
            if (DateTime.UtcNow > deadline) { failure = new TimeoutException("申请历史导航未完成。"); viewer?.Close(); timer.Stop(); return; }
            if (viewer == null) return;
            try
            {
                string text = CoreControls<TextBox>(viewer).Single().Text;
                if (!clicked)
                {
                    AssertSmoke(text.Contains("真实WPF保存事件") && text.Contains("材料版本"), "当前申请原文未显示。");
                    var previous = CoreControls<Button>(viewer).Single(item => Equals(item.Content, "查看前次申请"));
                    AssertSmoke(previous.IsEnabled, "前次申请导航未启用。"); clicked = true;
                    previous.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                if (!text.Contains(previousId) || !text.Contains("前次撤回材料")) return;
                AssertSmoke(text.Contains("已撤回"), "历史终态被覆盖。");
                CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-claim-history.png")); screenshots["claimHistory"] = "core-claim-history.png";
                inspected = true; viewer.Close(); timer.Stop();
            }
            catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };
        timer.Start();
        try { await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "材料与申请历史") && item.Tag == null)); }
        finally { timer.Stop(); }
        if (failure != null) throw failure;
        AssertSmoke(inspected, "申请材料历史未完成桌面导航。");
    }
    private async Task RunCoreSmoke()
    {
        string output = Path.GetFullPath(Environment.GetEnvironmentVariable("ACADEMIC_SMOKE_OUTPUT") ?? Path.Combine(AppContext.BaseDirectory, "core-smoke.json"));
        Directory.CreateDirectory(Path.GetDirectoryName(output)!);
        var checks = new JsonArray(); var screenshots = new JsonObject();
        var report = new JsonObject { ["ok"] = false, ["checks"] = checks, ["screenshots"] = screenshots, ["api"] = ServerAddress.Text,
            ["mode"] = "sequential native WPF business acceptance; local synthetic records only" };
        var owner = api;
        using var reviewer = new ApiClient(ServerAddress.Text);
        busy = true;
        try
        {
            AssertSmoke(ServerEndpoint.IsLocalDemo(ServerAddress.Text), "业务验收只允许本机8080演示API。");
            string suffix = Guid.NewGuid().ToString("N"), username = "core-" + suffix[..12], password = "CoreTest-" + suffix;
            await owner.Post("api/auth/register", new { username, password, displayName = "核心业务模拟科研人员" });
            var login = await owner.Post("api/auth/login", new { username, password });
            owner.Token = login.Text("token"); account = login["user"]!.DeepClone();
            var admin = await reviewer.Post("api/auth/login", new { username = "admin", password = Environment.GetEnvironmentVariable("ACADEMIC_SMOKE_ADMIN_PASSWORD") ?? "DemoPass2026!" });
            reviewer.Token = admin.Text("token");
            await CreateAndSubmit("IDENTITY", account.Text("id"), "真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：本机合成账号身份流程验收，机构I1，无真实身份主张。", "");
            var identity = (await owner.Get("api/claims")).Items().Single(item => item.Text("kind") == "IDENTITY");
            await ApproveSmokeClaim(reviewer, identity.Text("id"), account.Text("id"));
            account = await owner.Get("api/auth/me"); ConfigureWorkspace(); UpdateAccount();
            var previous = await owner.Post("api/portal-applications", new { name = "前次合成门户", institutionId = "I1", bio = "", sourceUrl = "https://example.org/previous/" + suffix, orcid = "", simulated = true, evidence = "前次撤回材料，必须留在历史申请中。" });
            await owner.Post("api/claims/" + previous.Text("id") + "/actions", new { version = previous.Number("version"), action = "WITHDRAW", reason = "合成历史导航验收", evidence = (string?)null });
            report["previousClaimId"] = previous.Text("id");
            Dataset.SelectedIndex = 0; SwitchPage(6); await LoadMine();

            await CoreFillRequest("申请新建门户", editor =>
            {
                var boxes = CoreControls<TextBox>(editor).Where(item => AutomationProperties.GetName(item) != "").ToDictionary(AutomationProperties.GetName);
                boxes["姓名 *"].Text = "门户界面模拟" + suffix[..8];
                boxes["公开来源页面 *（http:// 或 https://）"].Text = "https://example.org/core-portal/" + suffix;
                boxes["身份、机构及新建依据 *"].Text = "门户表单经真实WPF保存事件提交的私有合成材料。";
                CoreControls<ComboBox>(editor).Single().SelectedValue = "I1";
                CoreControls<CheckBox>(editor).Single().IsChecked = true;
            }, output, "core-portal-form", screenshots);
            var draft = MyClaims.Items.OfType<ClaimVm>().Single(item => item.Data.Text("kind") == "PORTAL_NEW" && item.Data.Text("state") == "DRAFT");
            AssertSmoke(draft.Data.Text("state") == "DRAFT", "新建门户表单没有保存草稿。"); checks.Add("portal-native-form-save");
            MyClaims.SelectedItem = draft; await CoreClick(ResubmitClaim);
            AssertSmoke((await owner.Get("api/claims/" + draft.Id)).Text("state") == "PENDING_REVIEW", "桌面提交没有进入待审。"); checks.Add("portal-native-submit");

            api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8); await LoadAdmin();
            busy = false; ReviewGrid.SelectedItem = ReviewGrid.Items.OfType<ClaimVm>().Single(item => item.Id == draft.Id);
            DateTime selectDeadline = DateTime.UtcNow.AddSeconds(20);
            while (busy) { if (DateTime.UtcNow > selectDeadline) throw new TimeoutException("审核材料未加载。"); await Task.Delay(100); }
            busy = true;
            AssertSmoke(ReviewPortalResolution.Visibility == Visibility.Visible && ReviewEvidence.Text.Contains("门户界面模拟"), "新建门户审核资料未显示。");
            await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "领取审核")));
            ReviewPortalTarget.Text = "新建"; ReviewReason.Text = "仅合成资料，核对机构、同名候选和公开来源后显式新建。";
            await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "通过")));
            var approved = await owner.Get("api/claims/" + draft.Id);
            AssertSmoke(approved.Text("state") == "APPROVED", "桌面审核未成功：" + BannerText.Text);
            AssertSmoke((await owner.Get("api/auth/me")).Text("scholarId") != "", "门户授权没有生效。");
            AssertSmoke((await owner.Get("api/me/outcomes")).Items().Count() == 0, "新建门户意外确认了成果。"); checks.Add("portal-native-admin-resolution-and-approval");
            AssertSmoke(approved["materials"]!.Items().Any(item => item.Text("evidence").Contains("真实WPF保存事件")), "原始表单材料没有保留。");
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-portal-approved.png")); screenshots["portalApproved"] = "core-portal-approved.png";
            api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(6); await LoadMine();
            MyClaims.SelectedItem = MyClaims.Items.OfType<ClaimVm>().Single(item => item.Id == draft.Id);
            await CoreInspectHistory(previous.Text("id"), output, screenshots); checks.Add("claim-native-material-history");
            var publishedWorks = new JsonArray();
            foreach (string kind in new[] { "PATENT", "PROJECT", "AWARD" })
            {
                api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(6); await LoadMine();
                string title = "界面补录" + kind + suffix[..8];
                await CoreFillRequest("补录非论文成果", editor =>
                {
                    CoreControls<ComboBox>(editor).Single(item => AutomationProperties.GetName(item) == "成果类型 *").SelectedValue = kind;
                    editor.UpdateLayout();
                    var boxes = CoreControls<TextBox>(editor).Where(item => AutomationProperties.GetName(item) != "").ToDictionary(AutomationProperties.GetName);
                    boxes["成果名称 *"].Text = title;
                    boxes["成果时间（专利：授权时间，可空；项目/获奖：资助/奖励年度YYYY）"].Text = kind == "PATENT" ? "" : "2026";
                    boxes["实际编号或来源行编号 *（保留前导零）"].Text = "00" + suffix + kind;
                    boxes["司法辖区 / 资助机构 / 奖励体系 *"].Text = "模拟主管" + suffix;
                    boxes["来源记录标识 *（编号或来源页面加行号）"].Text = suffix + kind;
                    boxes["可追溯的公开来源 *（http:// 或 https://）"].Text = "https://example.org/core-supplement/" + suffix + kind;
                    boxes["核验依据 *（仅本人和审核员可见）"].Text = "真实WPF补录表单产生的私有核验材料。";
                    boxes.Single(pair => pair.Key.StartsWith("来源贡献人")).Value.Text = account!.Text("scholarName") + " | " + account.Text("scholarId") + " | I1";
                    CoreControls<ListBox>(editor).Single().SelectedItem = CoreControls<ListBox>(editor).Single().Items.OfType<ReferenceItem>().Single(item => item.Id == "I1");
                    CoreControls<CheckBox>(editor).Single().IsChecked = true;
                    CoreControls<ComboBox>(editor).Single(item => AutomationProperties.GetName(item) == "编号的实际类型 *").SelectedValue = kind == "PATENT" ? "application_number" : kind == "PROJECT" ? "approval_number" : "award_project_number";
                    if (kind == "PATENT") { boxes[SupplementFields["grantEvidence"]].Text = "https://example.org/official-grant/" + suffix; boxes[SupplementFields["applicants"]].Text = "模拟申请单位"; }
                    if (kind == "AWARD") { boxes[SupplementFields["awardName"]].Text = "模拟奖项"; boxes[SupplementFields["awardeeInstitutions"]].Text = "模拟正式完成单位"; }
                }, output, "core-supplement-" + kind, screenshots);
                var supplement = MyClaims.Items.OfType<ClaimVm>().Single(item => item.Data.Text("kind") == "SUPPLEMENT" && item.TargetLabel == title);
                MyClaims.SelectedItem = supplement; await CoreClick(ResubmitClaim);
                AssertSmoke((await owner.Get("api/claims/" + supplement.Id)).Text("state") == "PENDING_REVIEW", "补录未进入待审。");
                api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8); await LoadAdmin();
                busy = false; ReviewGrid.SelectedItem = ReviewGrid.Items.OfType<ClaimVm>().Single(item => item.Id == supplement.Id);
                DateTime loadDeadline = DateTime.UtcNow.AddSeconds(20);
                while (busy) { if (DateTime.UtcNow > loadDeadline) throw new TimeoutException("补录审核资料未加载。"); await Task.Delay(100); }
                busy = true; AssertSmoke(ReviewEvidence.Text.Contains(title), "补录类型资料未展示给审核员。");
                await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "领取审核")));
                ReviewReason.Text = "合成资料审核，核对角色、时间、来源和重复候选后发布。";
                await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "通过")));
                var decision = await owner.Get("api/claims/" + supplement.Id);
                AssertSmoke(decision.Text("state") == "APPROVED", "补录审核失败：" + BannerText.Text);
                string workId = decision["supplement"]!.Text("approvedWorkId");
                var record = await owner.Get("api/works/" + workId);
                AssertSmoke(record.Text("type") == kind && record.Text("title") == title, "公开目录未展示已通过的补录成果。");
                AssertSmoke(record["contributors"]!.Items().Single().Text("role") == (kind == "PATENT" ? "INVENTOR" : kind == "PROJECT" ? "PI" : "AWARDEE"), "补录角色语义错误。");
                AssertSmoke((await owner.Get("api/me/outcomes")).Items().Count() == 0, "补录发布意外确认了个人贡献。");
                publishedWorks.Add(workId); checks.Add("supplement-native-publish-" + kind);
            }
            var indexClaims = new JsonArray();
            foreach (string kind in new[] { "PAPER", "ISSUE", "JOURNAL", "CONFERENCE" })
            {
                api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(6); await LoadMine();
                string paper = "补采界面合成论文" + suffix[..8], venue = "合成来源" + kind + suffix[..8];
                await CoreFillRequest("论文补采申请", editor =>
                {
                    CoreControls<ComboBox>(editor).Single().SelectedValue = kind;
                    var boxes = CoreControls<TextBox>(editor).Where(item => System.Windows.Automation.AutomationProperties.GetName(item) != "").ToDictionary(System.Windows.Automation.AutomationProperties.GetName);
                    boxes["论文标题（单篇必填）"].Text = paper;
                    boxes["期刊 / 会议名称（期刊可用ISSN代替）"].Text = venue;
                    boxes["出版年度（期次必填，其余可空）"].Text = "2010";
                    if (kind == "ISSUE") { boxes["卷（期次必填）"].Text = "13"; boxes["期（期次必填）"].Text = "2"; }
                    boxes["源站页面 *（http:// 或 https://）"].Text = "https://example.org/index-scope/" + suffix;
                    boxes["申请说明与依据 *（仅本人和审核员可见）"].Text = "合成范围，仅用于本地表单、审核建任务和进度验收，未宣称来源有此记录。";
                    boxes["本次原始记录预算（1–10000，到量未扫描完会标记部分完成）"].Text = "5";
                }, output, "core-index-" + kind, screenshots);
                var index = MyClaims.Items.OfType<ClaimVm>().Single(item => item.Data.Text("kind") == "INDEX" && item.Data.Text("state") == "DRAFT");
                MyClaims.SelectedItem = index; await CoreClick(ResubmitClaim);
                AssertSmoke((await owner.Get("api/claims/" + index.Id)).Text("state") == "PENDING_REVIEW", "补采提交未完成：" + BannerText.Text);
                api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8); await LoadAdmin();
                busy = false; ReviewGrid.SelectedItem = ReviewGrid.Items.OfType<ClaimVm>().Single(item => item.Id == index.Id);
                DateTime limit = DateTime.UtcNow.AddSeconds(20); while (busy) { if (DateTime.UtcNow > limit) throw new TimeoutException("补采审核资料没有加载。"); await Task.Delay(100); } busy = true;
                AssertSmoke(ReviewIndexProgress.Visibility == Visibility.Visible && ReviewEvidence.Text.Contains(venue), "补采审核入口或范围未显示。");
                await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "领取审核")));
                ReviewReason.Text = "合成范围，核对类型和出版年度；批准仅建待采集任务。";
                await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "通过")));
                var state = await owner.Get("api/index-applications/" + index.Id);
                AssertSmoke(state.Text("processingState") == "WAITING" && state["tasks"]!.Items().Count() == 1, "补采批准未建立唯一待执行任务。");
                await CoreInspectIndexProgress(index.Id, output, "core-index-progress-" + kind, screenshots, true);
                AssertSmoke((await owner.Get("api/index-applications/" + index.Id)).Text("processingState") == "STOPPED", "桌面停止补采没有生效。");
                api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(6); await LoadMine();
                MyClaims.SelectedItem = MyClaims.Items.OfType<ClaimVm>().Single(item => item.Id == index.Id);
                await CoreInspectIndexProgress(index.Id, output, "core-index-owner-" + kind, screenshots, false);
                indexClaims.Add(index.Id); checks.Add("index-native-apply-review-progress-" + kind);
            }
            api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(0);
            string correctionWork = publishedWorks[0]!.GetValue<string>(); var prior = await api.Get("api/works/" + correctionWork); long priorRevision = prior.Number("revision");
            await ShowDetail(correctionWork, null);
            string correctedTitle = "界面审核纠错" + suffix[..8];
            await CoreFillRequest("申请纠错", editor =>
            {
                var boxes = CoreControls<TextBox>(editor).Where(item => AutomationProperties.GetName(item) != "").ToDictionary(AutomationProperties.GetName);
                boxes["修订后成果名称 *"].Text = correctedTitle; boxes["私有纠错说明与证据 *"].Text = "本机合成私有纠错证明，禁止作为公开原文。"; boxes["修订核验来源 *（http:// 或 https://）"].Text = "https://example.org/core-correction/" + suffix;
            }, output, "core-correction-form", screenshots);
            var correction = MyClaims.Items.OfType<ClaimVm>().Single(item => item.Data.Text("kind") == "CORRECTION" && item.Data.Text("state") == "DRAFT"); MyClaims.SelectedItem = correction; await CoreClick(ResubmitClaim);
            api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8); await LoadAdmin();
            busy = false; ReviewGrid.SelectedItem = ReviewGrid.Items.OfType<ClaimVm>().Single(item => item.Id == correction.Id);
            DateTime correctionLimit = DateTime.UtcNow.AddSeconds(20); while (busy) { if (DateTime.UtcNow > correctionLimit) throw new TimeoutException("纠错审核资料未加载。"); await Task.Delay(100); } busy = true;
            AssertSmoke(ReviewEvidence.Text.Contains(correctedTitle) && ReviewEvidence.Text.Contains("当前公开资料"), "纠错前后对比未展示。");
            await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "领取审核"))); ReviewReason.Text = "核对合成公开证据后发布题名修订。"; await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "通过")));
            var afterCorrection = await owner.Get("api/works/" + correctionWork); AssertSmoke(afterCorrection.Text("title") == correctedTitle, "纠错未发布：" + BannerText.Text);
            AssertSmoke((await owner.Get($"api/works/{correctionWork}?revision={priorRevision}")).Text("title") == prior.Text("title"), "纠错覆盖了旧版本。"); checks.Add("correction-native-review-and-old-release");
            var conflictRecord = (await owner.Get("api/works/" + correctionWork + "/correction-template"))["work"]!.DeepClone(); conflictRecord["title"] = "来源冲突界面提案" + suffix[..8]; conflictRecord["sourceKey"] = "other-" + suffix;
            await reviewer.Post("api/admin/imports", new { requestKey = "core-conflict-" + suffix, sourceName = "CoreConflict" + suffix, works = new[] { conflictRecord } });
            SwitchPage(7); AdminCatalogTabs.SelectedIndex = 3; await LoadQuality();
            var conflict = QualityConflicts.Items.OfType<MetadataConflictVm>().Single(item => item.Data.Text("workId") == correctionWork && item.Data.Text("state") == "OPEN"); QualityConflicts.SelectedItem = conflict;
            await CoreResolveConflict(output, screenshots); AssertSmoke((await reviewer.Get("api/admin/quality/conflicts/" + conflict.Data.Text("id"))).Text("state") == "ADOPTED", "冲突界面裁决未生效。"); checks.Add("quality-native-compare-and-adopt");
            api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(0); await ShowDetail(correctionWork, null);
            await CoreFillRequest("反馈资料问题", editor =>
            {
                var boxes = CoreControls<TextBox>(editor).Where(item => AutomationProperties.GetName(item) != "").ToDictionary(AutomationProperties.GetName);
                boxes["问题描述与证据 *"].Text = "合成私有反馈说明，用于受理流程验收。"; boxes["可核查的证据页面 *（http:// 或 https://）"].Text = "https://example.org/core-feedback/" + suffix;
            }, output, "core-feedback-form", screenshots);
            var feedbackRows = await owner.Get("api/me/feedback"); string feedbackId = feedbackRows["items"]!.Items().First().Text("id");
            api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8);
            await CoreReviewFeedback(feedbackId, output, screenshots); AssertSmoke((await owner.Get("api/feedback/" + feedbackId)).Text("state") == "RESOLVED", "反馈原生受理未完成。"); checks.Add("feedback-native-submit-review-and-receipt");
            api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(0);
            await CreateAndSubmit("OUTCOME", correctionWork, "原生门户统计验收，单独确认个人贡献。", "INVENTOR");
            var contribution = (await owner.Get("api/claims")).Items().Single(item => item.Text("kind") == "OUTCOME" && item.Text("targetId") == correctionWork);
            await ApproveSmokeClaim(reviewer, contribution.Text("id"), account.Text("id"));
            await ShowDetail(correctionWork, null); string scholarId = account.Text("scholarId");
            await CoreInspectPersonalPortal(scholarId, correctionWork, output, screenshots); checks.Add("scholar-native-author-portal-partitions-and-return");
            AssertSmoke(WorkList.Items.Count == 0 || activeQuery == null || DetailPanel.Children.OfType<TextBlock>().Any(item => item.Text.Contains(correctionWork)), "返回门户后成果详情丢失。");
            SwitchPage(5); await LoadMine(); await CoreInspectMyStatistics(output, screenshots); checks.Add("personal-native-private-statistics");
            string targetDoi = "10.5555/core-target-" + suffix, citingDoi = "10.5555/core-citing-" + suffix;
            object PaperFixture(string doi, object details, string oaStatus) => new { type = "PAPER", title = doi == targetDoi ? "库内参考论文" : "论文访问合成验收", date = "2026", doi, abstractText = "公开合成说明", venue = "模拟期刊", citationCount = 0, citationSource = "NativeFixture", oaStatus, simulated = true, sourceKey = doi, sourceUrl = "https://example.org/native-paper/" + suffix, contributors = Array.Empty<object>(), institutionIds = Array.Empty<string>(), fields = Array.Empty<string>(), details };
            await reviewer.Post("api/admin/imports", new { requestKey = "core-paper-" + suffix, sourceName = "NativePaperAccess", works = new[] { PaperFixture(targetDoi, new { pageOrArticleNumber = "eOpenAlex-0007" }, "UNKNOWN"), PaperFixture(citingDoi, new { volume = "42", issue = "7", pages = "101–119", firstPage = "101", lastPage = "119", articleNumber = "e2026-007", paperAccess = new { oaSource = "模拟开放仓储", oaEvidenceUrl = "https://example.org/oa-evidence", oaLandingPage = "https://example.org/open-version", oaPdfUrl = "https://example.org/open.pdf", referencesSource = "模拟参考清单", referencesEvidenceUrl = "https://example.org/references", referenceTotal = 1, references = new[] { new { doi = targetDoi, title = "库内参考论文", citation = "有来源的引文方向，不能作为共著证据。" } } } }, "OPEN") } });
            string citingId = (await owner.Get("api/works?dataset=demo&q=" + Uri.EscapeDataString(citingDoi)))["items"]!.Items().Single().Text("id"); string targetId = (await owner.Get("api/works?dataset=demo&q=" + Uri.EscapeDataString(targetDoi)))["items"]!.Items().Single().Text("id");
            SwitchPage(0); await ShowDetail(citingId, null);
            var bibliography = CoreControls<TextBlock>(DetailPanel).Single(text => AutomationProperties.GetAutomationId(text) == "PaperBibliography");
            AssertSmoke(bibliography.Text == "卷：42 · 期：7 · 页码：101–119 · 文章编号：e2026-007" && CoreControls<TextBlock>(DetailPanel).Count(text => text.Text.Contains("e2026-007")) == 1 && !CoreControls<TextBlock>(DetailPanel).Any(text => IsPaperBibliographicField(text.Text)), "主详情卷期页或文章编号缺失、重复，或将起止页重复展示。");
            AssertSmoke(CoreControls<Button>(DetailPanel).Count(item => item.ToolTip?.ToString() is "https://example.org/oa-evidence" or "https://example.org/open-version" or "https://example.org/open.pdf") == 3, "OA来源或访问地址未呈现。");
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-paper-access-detail.png")); screenshots["paperAccessDetail"] = "core-paper-access-detail.png";
            double paperDetailOffset = WorkDetailScroll.VerticalOffset;
            WorkDetailScroll.ScrollToVerticalOffset(Math.Max(0, bibliography.TransformToAncestor(DetailPanel).Transform(new Point()).Y - 40)); WorkDetailScroll.UpdateLayout();
            var paperViewport = CoreControls<ScrollContentPresenter>(WorkDetailScroll).First();
            Rect bibliographyBounds = bibliography.TransformToAncestor(paperViewport).TransformBounds(new Rect(bibliography.RenderSize));
            AssertSmoke(bibliographyBounds.Left >= -1 && bibliographyBounds.Top >= -1 && bibliographyBounds.Right <= paperViewport.ActualWidth + 1 && bibliographyBounds.Bottom <= paperViewport.ActualHeight + 1, "主详情题录没有完整落在可见滚动视口中。");
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-paper-bibliography-detail.png")); screenshots["paperBibliographyDetail"] = "core-paper-bibliography-detail.png";
            WorkDetailScroll.ScrollToVerticalOffset(paperDetailOffset); WorkDetailScroll.UpdateLayout();
            await CoreInspectReferences(targetId, output, screenshots); checks.Add("paper-native-access-references-and-local-link");
            await CoreInspectDoi(citingDoi, output, screenshots); checks.Add("paper-native-doi-resolver");
            SwitchPage(5); await LoadMine(); MyWorks.SelectedItem = MyWorks.Items.OfType<WorkVm>().Single(w => w.Id == correctionWork); PersonalOutcomeNote.Text = "生命周期原生验收：私有说明在删除恢复后完整保留。"; await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "保存个人信息")));
            long beforeLifecycle = (await owner.Get("api/works/" + correctionWork)).Number("revision");
            api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(7); AdminCatalogTabs.SelectedIndex = 1; await LoadAdminCatalog(); UpdateLayout();
            await CoreLifecycleActions(correctionWork, new[] { "标记撤稿 / 失效", "软删除" }, new[] { "撤稿 / 失效", "已软删除" }, output, screenshots);
            AssertSmoke((await owner.Get($"api/works/{correctionWork}?revision={beforeLifecycle}")).Text("lifecycleState") == "ACTIVE", "软删除破坏旧版本。");
            api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(5); await LoadMine(); AssertSmoke(MyWorks.Items.Count == 0, "软删除成果仍在有效个人列表。"); await CoreInspectInactiveOutcome(output, screenshots);
            api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(7); AdminCatalogTabs.SelectedIndex = 1; await LoadAdminCatalog(); UpdateLayout();
            await CoreLifecycleActions(correctionWork, new[] { "恢复", "解除撤稿 / 失效" }, new[] { "撤稿 / 失效", "有效" }, output, screenshots);
            api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(5); await LoadMine(); AssertSmoke(MyWorks.Items.OfType<WorkVm>().Single().PersonalNote.Contains("删除恢复后完整保留"), "恢复后本人说明丢失。"); checks.Add("lifecycle-native-retract-delete-private-history-and-restore");
            string governedUser = account.Text("id");
            api = reviewer; account = admin["user"]!.DeepClone(); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(8); await LoadAdmin();
            await CoreGovernAuthorization(governedUser, false, output, screenshots);
            AssertSmoke((await owner.Get("api/me/outcomes")).Items().Count() == 0 && (await owner.Get("api/me/outcome-archives")).Items().Single().Text("personalNote").Contains("删除恢复后完整保留"), "撤销关联未保留本人说明。");
            await CoreGovernAuthorization(governedUser, true, output, screenshots);
            AssertSmoke((await owner.Get("api/auth/me")).Text("scholarId") == "", "解除门户未生效。");
            api = owner; account = await owner.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(5); UpdateLayout(); await CoreInspectInactiveOutcome(output, screenshots); checks.Add("authorization-native-revoke-unbind-and-private-archive");
            await CoreVerifyWorkMerge(owner, reviewer, admin, scholarId, suffix, output, screenshots); checks.Add("merge-native-compare-redirect-recollect-and-private-archives");
            await CoreVerifyPagination(output, screenshots); checks.Add("search-native-page-sizes-return-failure-and-login-cancel");
            await CoreVerifyInitialLogout(username, password, output, screenshots); checks.Add("search-native-initial-logout-loads-public-catalog");
            await CoreVerifyMatchReviews(reviewer, admin, suffix, output, screenshots); checks.Add("match-native-source-candidates-adopt-keep-reject-and-multiple-affiliations");
            await CoreVerifyAdminDashboard(reviewer, admin, output, screenshots); checks.Add("admin-native-todos-filter-imports-and-audit-pagination");
            await CoreVerifyAdvancedSearch(reviewer, suffix, output, screenshots); checks.Add("advanced-search-native-multi-fields-taxonomy-return-and-recovery");
            await CoreVerifyInstitutionDirectory(reviewer, suffix, output, screenshots); checks.Add("institution-native-governance-history-and-scholar-fields");
            await CoreVerifyGraphNetwork(reviewer, suffix, output, screenshots); checks.Add("graph-native-complete-pan-paths-evidence-version-return-limit-origin");
            await CoreVerifyCatalogRecovery(output, screenshots); checks.Add("catalog-native-unavailable-version-explicit-latest-search-statistics-network-and-return");
            api = reviewer; account = await reviewer.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(9); await LoadAdminStats();
            var retention = await reviewer.Get("api/admin/catalog-retention");
            await CoreFillRequest("目录版本保留与回收", dialog =>
            {
                AssertSmoke(CoreControls<TextBlock>(dialog).Any(label => label.Text.Contains($"旧版本保留 {retention.Number("retentionHours")} 小时") && label.Text.Contains($"当前版本 {retention.Number("currentRevision")}")), "原生保留策略与服务端版本不一致。");
                CoreControls<TextBox>(dialog).Single(field => AutomationProperties.GetName(field) == "回收理由").Text = "隔离原生验收库，核对过期索引回收及审计";
            }, output, "core-catalog-retention", screenshots);
            var reclaimed = await reviewer.Get("api/admin/catalog-retention");
            AssertSmoke(reclaimed.Number("lastReclaimedAt") > 0 && retention.Number("currentRevision") == reclaimed.Number("currentRevision") && BannerText.Text.Contains("回收已记录"), "回收没有显示处理结果，或错误推进了公开版本。");
            checks.Add("catalog-retention-policy-and-audited-reclaim");
            await CoreVerifyOpenAlexForm(reviewer, suffix, output, screenshots); checks.Add("openalex-native-bounded-form-reset-budget-and-unstarted-task");
            await CoreVerifyStatisticsTasks(reviewer, suffix, output, screenshots); checks.Add("statistics-native-rebuild-repeat-old-snapshot-and-versioned-drilldown");
            report["correctionClaim"] = correction.Id; report["feedbackId"] = feedbackId; report["indexClaims"] = indexClaims; report["publishedWorks"] = publishedWorks; report["claimId"] = draft.Id; report["ok"] = true;
        }
        catch (Exception ex) { report["error"] = ex.ToString(); }
        finally
        {
            try { if (owner.Token != null) await owner.Post("api/auth/logout", new { }); } catch { }
            try { if (reviewer.Token != null) await reviewer.Post("api/auth/logout", new { }); } catch { }
            await File.WriteAllTextAsync(output, report.ToJsonString()); busy = false; Close();
        }
    }
    private async Task CoreInspectIndexProgress(string id, string output, string picture, JsonObject screenshots, bool admin)
    {
        Exception? failure = null; bool stopped = false, seen = false; DateTime deadline = DateTime.UtcNow.AddSeconds(30);
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(item => item.Title == "补采申请与进度" && item.IsVisible && item.IsLoaded);
            if (DateTime.UtcNow > deadline) { failure = new TimeoutException("补采进度操作超时：" + id); viewer?.Close(); timer.Stop(); return; }
            if (viewer == null) return;
            try
            {
                var root = (Grid)viewer.Content; if (!root.IsEnabled) return;
                var heading = root.Children.OfType<TextBlock>().First();
                var buttons = CoreControls<Button>(viewer).ToList();
                if (admin && !stopped)
                {
                    AssertSmoke(heading.Text.Contains("待采集"), "管理员进度没有显示待采集。");
                    CoreControls<TextBox>(viewer).Single(item => !item.IsReadOnly && item.MaxLength == 2000).Text = "合成范围验收后停止，避免请求真实不存在的内容。";
                    var stop = buttons.Single(item => Equals(item.Content, "停止采集")); AssertSmoke(stop.IsEnabled, "停止按钮不可用。");
                    stopped = true; stop.RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                if (admin && !heading.Text.Contains("已停止")) return;
                if (!admin)
                {
                    AssertSmoke(heading.Text.Contains("已停止"), "申请人进度没有更新停止状态。");
                    AssertSmoke(buttons.Where(item => Equals(item.Content, "停止采集") || Equals(item.Content, "接续 / 重试")).All(item => !item.IsVisible), "普通申请人看到了管理员控制按钮。");
                }
                CoreControls<TabControl>(viewer).Single().SelectedIndex = 1; viewer.UpdateLayout();
                AssertSmoke(CoreControls<TextBox>(viewer).Single(item => item.IsReadOnly && item.AcceptsReturn).Text.Contains("2010"), "补采范围和历史执行信息未显示。");
                CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, picture + ".png")); screenshots[picture] = picture + ".png";
                seen = true; viewer.Close(); timer.Stop();
            }
            catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };
        timer.Start();
        try { await CoreClick(admin ? ReviewIndexProgress : InspectIndexRequest); } finally { timer.Stop(); }
        if (failure != null) throw failure; AssertSmoke(seen, "补采进度未完成验收。");
    }
    private async Task CoreResolveConflict(string output, JsonObject screenshots)
    {
        Exception? failure = null; bool clicked = false; DateTime deadline = DateTime.UtcNow.AddSeconds(30);var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(item => item.Title == "来源冲突比较与裁决" && item.IsVisible);
            if (DateTime.UtcNow > deadline) { failure = new TimeoutException("冲突裁决窗口超时。"); viewer?.Close(); timer.Stop(); return; } if (viewer == null) return;
            try
            {
                var root = (DockPanel)viewer.Content; if (!root.IsEnabled) return;
                if (clicked) { var error = CoreControls<TextBlock>(viewer).Last().Text; if (!string.IsNullOrWhiteSpace(error)) throw new InvalidOperationException(error); return; }
                AssertSmoke(CoreControls<TextBox>(viewer).Count(item => item.IsReadOnly) == 2, "未展示两方来源内容。");
                CoreControls<TextBox>(viewer).Single(item => !item.IsReadOnly).Text = "核对两个来源后采纳合成提案并锁定，保留旧版本。";
                CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-quality-compare.png")); screenshots["qualityCompare"] = "core-quality-compare.png";
                clicked = true; CoreControls<Button>(viewer).Single(item => Equals(item.Content, "采纳提案")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            } catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };timer.Start();try {await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "比较来源并裁决")));}finally {timer.Stop();}if (failure != null) throw failure;AssertSmoke(clicked,"未完成冲突裁决按钮操作。");
    }
    private async Task CoreReviewFeedback(string id, string output, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; DateTime deadline = DateTime.UtcNow.AddSeconds(40); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(item => item.Title == "公众反馈审核" && item.IsVisible);
            if (DateTime.UtcNow > deadline) { failure = new TimeoutException("公众反馈审核超时。"); viewer?.Close(); timer.Stop(); return; } if (viewer == null) return;
            try
            {
                var root = (Grid)viewer.Content; if (!root.IsEnabled) return; var grid = CoreControls<DataGrid>(viewer).Single();
                if (stage == 0) { grid.SelectedItem = grid.Items.Cast<object>().Single(item => (string)item.GetType().GetProperty("Id")!.GetValue(item)! == id); stage = 1; return; }
                var text = CoreControls<TextBox>(viewer).Single(item => item.IsReadOnly).Text;
                if (stage == 1) { AssertSmoke(text.Contains("合成私有反馈"), "审核员未看到反馈原文。"); stage = 2; CoreControls<Button>(viewer).Single(item => Equals(item.Content, "领取")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return; }
                if (stage == 2) { if (!text.StartsWith("审核中")) return; CoreControls<TextBox>(viewer).Single(item => item.ToolTip?.ToString() == "处理依据").Text = "核对合成反馈后已处理，记录原始证据及结论。"; stage = 3; CoreControls<Button>(viewer).Single(item => Equals(item.Content, "已处理")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return; }
                if (!text.StartsWith("已处理")) return;
                CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-feedback-reviewed.png")); screenshots["feedbackReviewed"] = "core-feedback-reviewed.png"; stage = 4; viewer.Close(); timer.Stop();
            } catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        }; timer.Start();try {await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "数据反馈 / 受理查询")));}finally {timer.Stop();}if (failure != null) throw failure;AssertSmoke(stage==4,"反馈审核未完成。");
    }
    private async Task CoreInspectPersonalPortal(string scholarId, string workId, string output, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; DateTime deadline = DateTime.UtcNow.AddSeconds(40); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(item => item.Title == "学者公开门户" && item.IsVisible);
            if (DateTime.UtcNow > deadline) { failure = new TimeoutException("学者门户导航超时。"); foreach (var child in Application.Current.Windows.OfType<Window>().Where(w => w != this).ToList()) child.Close(); timer.Stop(); return; } if (viewer == null) return;
            try
            {
                var root = (Grid)viewer.Content; if (!root.IsEnabled) return;
                var rows = CoreControls<DataGrid>(viewer).Single(); var section = CoreControls<ComboBox>(viewer).Single(item => AutomationProperties.GetAutomationId(item) == "PortalSection");
                if (stage == 0)
                {
                    AssertSmoke(rows.Items.OfType<WorkVm>().Single().Id == workId, "确认分区未显示独立审核的成果。");
                    AssertSmoke(CoreControls<TextBlock>(viewer).Any(item => item.Text.Contains(scholarId) && item.Text.Contains("确认成果 1 项")), "公开确认统计不正确。");
                    CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-public-portal-confirmed.png")); screenshots["publicPortalConfirmed"] = "core-public-portal-confirmed.png";
                    stage = 1; section.SelectedIndex = 1; return;
                }
                if (stage == 1)
                {
                    AssertSmoke(rows.Items.Count == 2 && rows.Items.OfType<WorkVm>().All(w => w.Id != workId), "来源候选分区未排除已确认成果。");
                    CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-public-portal-candidates.png")); screenshots["publicPortalCandidates"] = "core-public-portal-candidates.png";
                    stage = 2; section.SelectedIndex = 0; return;
                }
                if (stage == 2)
                {
                    var tabs = CoreControls<TabControl>(viewer).Single(); tabs.SelectedIndex = 1; viewer.UpdateLayout();
                    CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-public-portal-statistics.png")); screenshots["publicPortalStatistics"] = "core-public-portal-statistics.png";
                    tabs.SelectedIndex = 0; viewer.UpdateLayout(); stage = 3; CoreControls<Button>(viewer).Single(item => Equals(item.Content, "查看所选成果")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return;
                }
                if (stage == 4) { viewer.Close(); stage = 5; timer.Stop(); }
            } catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };
        // Opening the detail is modal; a second timer can inspect and return from that child.
        var detailTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        detailTimer.Tick += (_, _) =>
        {
            if (stage != 3) return; var child = Application.Current.Windows.OfType<Window>().FirstOrDefault(item => item.Title == "公开成果详情" && item.IsVisible); if (child == null) return;
            try { AssertSmoke(CoreControls<Button>(child).Any(item => AutomationProperties.GetAutomationId(item) == "ScholarPortal:" + scholarId), "成果详情没有独立人物导航。"); stage = 4; child.Close(); }
            catch (Exception ex) { failure = ex; child.Close(); }
        };
        timer.Start(); detailTimer.Start();
        try
        {
            await CoreClick(CoreControls<Button>(this).Single(item => AutomationProperties.GetAutomationId(item) == "ScholarPortal:" + scholarId));
            // Contributor links use their own modal command, so CoreClick's global busy flag is not their completion signal.
            while (stage != 5 && failure == null) { if (DateTime.UtcNow > deadline) throw new TimeoutException("门户未完成导航及返回。"); await Task.Delay(100); }
        }
        finally { timer.Stop(); detailTimer.Stop(); }
        if (failure != null) throw failure; AssertSmoke(stage == 5, "学者门户未返回原成果。");
    }
    private async Task CoreInspectMyStatistics(string output, JsonObject screenshots)
    {
        Exception? failure = null; bool seen = false; var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(item => item.Title == "本人统计" && item.IsVisible); if (viewer == null) return;
            try { var labels = CoreControls<TextBlock>(viewer).Select(item => item.Text).ToList(); AssertSmoke(labels.Any(text => text.Contains("确认成果 1 项")) && labels.Any(text => text.Contains("本人申请状态")) && labels.Any(text => text.Contains("已通过")), "本人统计缺少成果或私有申请分布。"); CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-personal-statistics.png")); screenshots["personalStatistics"] = "core-personal-statistics.png"; seen = true; viewer.Close(); timer.Stop(); }
            catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "本人统计"))); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(seen, "本人统计窗口未完成验收。");
    }
    private async Task CoreInspectReferences(string targetId, string output, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; DateTime deadline = DateTime.UtcNow.AddSeconds(30); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "论文参考文献" && w.IsVisible); if (viewer == null) return;
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("参考论文导航超时。");
                if (stage == 0) { AssertSmoke(CoreControls<TextBlock>(viewer).Any(t => t.Text.Contains("模拟参考清单")), "参考来源未显示。"); CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-paper-references.png")); screenshots["paperReferences"] = "core-paper-references.png"; stage = 1; CoreControls<Button>(viewer).Single(b => AutomationProperties.GetAutomationId(b) == "LocalReference:" + targetId).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return; }
                if (stage == 1)
                {
                    var child = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "公开成果详情" && w.IsVisible); if (child == null) return;
                    AssertSmoke(CoreControls<TextBlock>(child).Any(t => t.Text == "库内参考论文"), "库内跳转目标不正确。");
                    AssertSmoke(CoreControls<TextBlock>(child).Single(text => AutomationProperties.GetAutomationId(text) == "PaperBibliography").Text == "页码或文章编号：eOpenAlex-0007", "参考链接详情未中性展示OpenAlex原始页码或文章编号。");
                    CoreCapture(child, Path.Combine(Path.GetDirectoryName(output)!, "core-paper-reference-bibliography.png")); screenshots["paperReferenceBibliography"] = "core-paper-reference-bibliography.png";
                    child.Close(); stage = 2; return;
                }
                if (stage == 2) { stage = 3; viewer.Close(); timer.Stop(); }
            } catch (Exception ex) { failure = ex; foreach (var child in Application.Current.Windows.OfType<Window>().Where(w => w != this).Reverse().ToList()) child.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(DetailPanel).Single(b => AutomationProperties.GetAutomationId(b) == "PaperReferences")); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(stage == 3, "参考文献未完成返回。");
    }
    private async Task CoreInspectDoi(string doi, string output, JsonObject screenshots)
    {
        Exception? failure = null; bool submitted = false, seen = false; DateTime deadline = DateTime.UtcNow.AddSeconds(30); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("DOI解析未完成。");
                var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(w => w.Title == "解析 DOI" && w.IsVisible);
                if (!submitted && editor != null) { CoreControls<TextBox>(editor).Single(item => AutomationProperties.GetName(item) == "DOI *").Text = "https://doi.org/" + doi; submitted = true; CoreControls<Button>(editor).Single(b => AutomationProperties.GetAutomationId(b) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return; }
                var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "DOI 解析结果" && w.IsVisible); if (viewer == null) return;
                AssertSmoke(CoreControls<TextBlock>(viewer).Any(t => t.Text == doi) && CoreControls<Button>(viewer).Any(b => b.Content?.ToString()?.StartsWith("查看库内论文") == true), "DOI解析结果缺少规范标识或本地目标。"); CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-paper-doi-resolver.png")); screenshots["paperDoiResolver"] = "core-paper-doi-resolver.png"; seen = true; viewer.Close(); timer.Stop();
            } catch (Exception ex) { failure = ex; foreach (var child in Application.Current.Windows.OfType<Window>().Where(w => w != this).Reverse().ToList()) child.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "解析 DOI"))); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(seen, "DOI解析未通过原生入口。");
    }
    private async Task CoreLifecycleActions(string id, string[] labels, string[] states, string output, JsonObject screenshots)
    {
        Exception? failure = null; bool searched = false, clicked = false; int action = 0; DateTime deadline = DateTime.UtcNow.AddSeconds(40); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "成果生命周期治理" && w.IsVisible); if (viewer == null) return;
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("生命周期治理超时。"); if (!((Grid)viewer.Content).IsEnabled) return;
                var boxes = CoreControls<TextBox>(viewer).ToList();
                if (!searched) { searched = true; boxes.Single(b => AutomationProperties.GetName(b) == "生命周期检索").Text = id; CoreControls<Button>(viewer).Single(b => Equals(b.Content, "检索")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent)); return; }
                string history = boxes.Single(b => b.IsReadOnly).Text;
                if (clicked)
                {
                    AssertSmoke(history.Contains("当前：" + states[action]), "生命周期动作未生效：" + labels[action] + " / " + history);
                    string picture = "core-lifecycle-" + (labels[action] == "软删除" ? "deleted" : labels[action] == "恢复" ? "restored-retracted" : labels[action] == "解除撤稿 / 失效" ? "active" : "retracted") + ".png"; CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, picture)); screenshots[picture] = picture;
                    action++; clicked = false; if (action == labels.Length) { viewer.Close(); timer.Stop(); return; }
                }
                boxes.Single(b => AutomationProperties.GetName(b) == "生命周期治理依据").Text = "原生合成记录，核对证据后执行" + labels[action]; boxes.Single(b => AutomationProperties.GetName(b) == "生命周期证据地址").Text = "https://example.org/native-lifecycle"; clicked = true; CoreControls<Button>(viewer).Single(b => Equals(b.Content, labels[action])).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            } catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "成果生命周期"))); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(action == labels.Length, "生命周期窗口未执行全部操作。");
    }
    private async Task CoreInspectInactiveOutcome(string output, JsonObject screenshots)
    {
        Exception? failure = null; bool seen = false; var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var viewer = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "本人失效成果与说明" && w.IsVisible); if (viewer == null) return;
            try { AssertSmoke(CoreControls<TextBlock>(viewer).Any(t => t.Text.Contains("私有说明在删除恢复后完整保留")), "失效成果的私有说明不可读。"); CoreCapture(viewer, Path.Combine(Path.GetDirectoryName(output)!, "core-lifecycle-private-inactive.png")); screenshots["lifecyclePrivateInactive"] = "core-lifecycle-private-inactive.png"; seen = true; viewer.Close(); timer.Stop(); } catch (Exception ex) { failure = ex; viewer.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "失效成果与说明"))); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(seen, "本人失效成果说明未验收。");
    }
    private async Task CoreGovernAuthorization(string userId, bool unbind, string output, JsonObject screenshots)
    {
        Exception? failure = null; int stage = 0; DateTime deadline = DateTime.UtcNow.AddSeconds(40); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault(w => w.IsVisible); if (editor == null) return;
            try
            {
                if (DateTime.UtcNow > deadline) throw new TimeoutException("关联治理窗口超时。");
                if (stage == 0 && editor.Title == "查找关联授权") { CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "账号或门户查询").Text = userId; stage = 1; }
                else if (stage == 1 && editor.Title == "选择关联账号") { AssertSmoke(CoreControls<ComboBox>(editor).Single().Items.Count == 1, "治理查询没有准确定位本人账号。"); stage = 2; }
                else if (stage == 2 && editor.Title == "核验并纠正关联")
                {
                    CoreControls<ComboBox>(editor).First().SelectedValue = unbind ? "UNBIND_PORTAL" : "REVOKE_OUTCOME"; CoreControls<CheckBox>(editor).Single().IsChecked = unbind;
                    CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "核验依据与处理原因 *").Text = "仅原生合成账号，证据核验后纠正错误关联。"; CoreControls<TextBox>(editor).Single(b => AutomationProperties.GetName(b) == "核验证据页面 *").Text = "https://example.org/native-authorization";
                    var scroll = CoreControls<ScrollViewer>(editor).First(); scroll.ScrollToEnd(); editor.UpdateLayout(); string picture = unbind ? "core-authorization-unbind.png" : "core-authorization-revoke.png"; CoreCapture(editor, Path.Combine(Path.GetDirectoryName(output)!, picture)); screenshots[picture] = picture; stage = 3;
                }
                else { if (stage == 3 && CoreControls<TextBlock>(editor).Any(t => AutomationProperties.GetAutomationId(t) == "RequestError" && t.Text.Length > 0)) throw new InvalidOperationException(CoreControls<TextBlock>(editor).Single(t => AutomationProperties.GetAutomationId(t) == "RequestError").Text); return; }
                CoreControls<Button>(editor).Single(b => AutomationProperties.GetAutomationId(b) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            } catch (Exception ex) { failure = ex; editor.Close(); timer.Stop(); }
        };
        timer.Start(); try { await CoreClick(CoreControls<Button>(this).Single(b => Equals(b.Content, "关联授权治理"))); } finally { timer.Stop(); } if (failure != null) throw failure; AssertSmoke(stage == 3, "关联授权治理未完成原生表单。");
    }
}
