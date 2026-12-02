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
        var content = (FrameworkElement)window.Content;
        AssertSmoke(content.ActualWidth > 100 && content.ActualHeight > 100, "业务窗口未完成可见布局。");
        var image = new RenderTargetBitmap(Math.Max(1, (int)Math.Ceiling(content.ActualWidth)), Math.Max(1, (int)Math.Ceiling(content.ActualHeight)), 96, 96, PixelFormats.Pbgra32);
        image.Render(content);
        var encoder = new PngBitmapEncoder(); encoder.Frames.Add(BitmapFrame.Create(image));
        using var file = File.Create(path); encoder.Save(file);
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
            await CreateAndSubmit("IDENTITY", account.Text("id"), "本机合成账号身份流程验收，机构I1，无真实身份主张。", "");
            var identity = (await owner.Get("api/claims")).Items().Single(item => item.Text("kind") == "IDENTITY");
            await ApproveSmokeClaim(reviewer, identity.Text("id"), account.Text("id"));
            account = await owner.Get("api/auth/me"); ConfigureWorkspace(); UpdateAccount();
            Dataset.SelectedIndex = 0; SwitchPage(6); await LoadMine();

            Exception? editorFailure = null; bool submitted = false;
            DateTime editorDeadline = DateTime.UtcNow.AddSeconds(40);
            var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
            timer.Tick += (_, _) =>
            {
                var editor = Application.Current.Windows.OfType<RequestEditor>().FirstOrDefault();
                if (DateTime.UtcNow > editorDeadline)
                {
                    editorFailure = new TimeoutException("新建门户弹窗操作未完成。"); editor?.Close(); timer.Stop(); return;
                }
                if (editor == null) return;
                try
                {
                    editor.UpdateLayout();
                    if (submitted)
                    {
                        var error = CoreControls<TextBlock>(editor).FirstOrDefault(item => AutomationProperties.GetAutomationId(item) == "RequestError");
                        if (error?.Text.Length > 0) throw new InvalidOperationException(error.Text);
                        return;
                    }
                    var boxes = CoreControls<TextBox>(editor).Where(item => AutomationProperties.GetName(item) != "").ToDictionary(AutomationProperties.GetName);
                    boxes["姓名 *"].Text = "门户界面模拟" + suffix[..8];
                    boxes["公开来源页面 *（http:// 或 https://）"].Text = "https://example.org/core-portal/" + suffix;
                    boxes["身份、机构及新建依据 *"].Text = "门户表单经真实WPF保存事件提交的私有合成材料。";
                    CoreControls<ComboBox>(editor).Single().SelectedValue = "I1";
                    CoreControls<CheckBox>(editor).Single().IsChecked = true;
                    CoreControls<ScrollViewer>(editor).First().ScrollToEnd(); editor.UpdateLayout();
                    string path = Path.Combine(Path.GetDirectoryName(output)!, "core-portal-form.png"); CoreCapture(editor, path); screenshots["portalForm"] = path;
                    submitted = true;
                    CoreControls<Button>(editor).Single(item => AutomationProperties.GetAutomationId(item) == "SaveRequest").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                }
                catch (Exception ex) { editorFailure = ex; editor.Close(); timer.Stop(); }
            };
            timer.Start();
            try { await CoreClick(CoreControls<Button>(this).Single(item => Equals(item.Content, "申请新建门户"))); }
            finally { timer.Stop(); }
            if (editorFailure != null) throw editorFailure;
            var draft = MyClaims.Items.OfType<ClaimVm>().Single(item => item.Data.Text("kind") == "PORTAL_NEW");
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
            report["claimId"] = draft.Id; report["ok"] = true;
        }
        catch (Exception ex) { report["error"] = ex.ToString(); }
        finally
        {
            try { if (owner.Token != null) await owner.Post("api/auth/logout", new { }); } catch { }
            try { if (reviewer.Token != null) await reviewer.Post("api/auth/logout", new { }); } catch { }
            await File.WriteAllTextAsync(output, report.ToJsonString()); busy = false; Close();
        }
    }
}
