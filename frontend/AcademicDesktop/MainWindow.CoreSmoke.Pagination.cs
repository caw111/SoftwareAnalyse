using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Threading;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyInitialLogout(string username, string password, string output, JsonObject screenshots)
    {
        var originalClient = api; var originalAccount = account?.DeepClone();
        using var initialSession = new ApiClient(ServerAddress.Text);
        try
        {
            var login = await initialSession.Post("api/auth/login", new { username, password }); initialSession.Token = login.Text("token"); api = initialSession; account = login["user"]!.DeepClone();
            ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(6);
            activeQuery = null; release = null; page = 0; total = 0; displayedDataset = null; displayedWorkId = null; searchListOffset = searchDetailOffset = 0;
            WorkList.ItemsSource = null; DetailPanel.Children.Clear(); SearchText.Clear(); YearFrom.Clear(); YearTo.Clear(); WorkType.SelectedIndex = Sort.SelectedIndex = 0; InstitutionFilter.SelectedIndex = ScholarFilter.SelectedIndex = FieldFilter.SelectedIndex = 0; WorkPageSize.SelectedIndex = 1; ExcludeRetracted.IsChecked = false;
            await CoreClick(SessionButton);
            AssertSmoke(account == null && initialSession.Token == null && Pages.SelectedIndex == 0 && activeQuery != null && WorkList.Items.Count > 0 && page == 0, "首次从本人管理页退出后没有加载访客目录。");
            AssertSmoke(originalClient.Token != null && (await originalClient.Get("api/auth/me")).Text("id") == originalAccount!.Text("id"), "独立退出测试影响了原科研会话。");
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-search-initial-logout.png")); screenshots["searchInitialLogout"] = "core-search-initial-logout.png";
        }
        finally { api = originalClient; account = originalAccount; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); busy = true; }
    }
    private async Task CoreSearchIdle()
    {
        DateTime deadline = DateTime.UtcNow.AddSeconds(40);
        while (busy) { if (DateTime.UtcNow > deadline) throw new TimeoutException("检索界面操作超时。"); await Task.Delay(100); }
        busy = true;
    }
    private async Task CoreSearchSize(int index)
    {
        busy = false; WorkPageSize.SelectedIndex = index; await CoreSearchIdle();
        AssertSmoke(Banner.Visibility != Visibility.Visible, "每页条数切换失败：" + BannerText.Text);
    }
    private async Task CoreVerifyPagination(string output, JsonObject screenshots)
    {
        AssertSmoke(DataScope == "demo", "分页原生验收只使用本机模拟目录。");
        var originalClient = api; var originalAccount = account?.DeepClone();
        try
        {
            SwitchPage(0); SearchText.Clear(); WorkType.SelectedIndex = Sort.SelectedIndex = 0;
            InstitutionFilter.SelectedIndex = ScholarFilter.SelectedIndex = FieldFilter.SelectedIndex = 0;
            YearFrom.Clear(); YearTo.Clear(); ExcludeRetracted.IsChecked = false; WorkPageSize.SelectedIndex = 1;
            await Search(true); AssertSmoke(total >= 20, "模拟目录不足以验证两个10条分页。");
            foreach (int index in new[] { 0, 1, 2, 3 })
            {
                await CoreSearchSize(index); int expectedSize = new[] { 10, 20, 50, 100 }[index];
                AssertSmoke(SearchPageSize == expectedSize && displayedPageSize == expectedSize && page == 0, "选择条数与实际分页状态不一致。");
                AssertSmoke(WorkList.Items.Count == Math.Min(total, expectedSize), "每页条数没有作用于真实API结果。");
                AssertSmoke(PageNumber.Text == $"1 / {Math.Max(1, (total + expectedSize - 1) / expectedSize)}", "页数没有跟随条数更新。");
            }
            await CoreSearchSize(0); long? version = release;
            var firstIds = WorkList.Items.OfType<WorkVm>().Select(w => w.Id).ToHashSet(); await CoreClick(NextPage);
            AssertSmoke(page == 1 && release == version && WorkList.Items.Count == 10, "下一页丢失了目录版本或页码。");
            AssertSmoke(WorkList.Items.OfType<WorkVm>().All(w => !firstIds.Contains(w.Id)), "相邻页包含重复成果。");
            busy = false; WorkList.SelectedIndex = 2; await CoreSearchIdle();
            string selectedId = ((WorkVm)WorkList.SelectedItem).Id; object resultSource = WorkList.ItemsSource;
            SearchListScroll()?.ScrollToVerticalOffset(2); WorkDetailScroll.ScrollToVerticalOffset(60); UpdateLayout(); CaptureSearchPosition();
            double listPosition = searchListOffset, detailPosition = searchDetailOffset;
            string originalText = SearchText.Text; SearchText.Text = "尚未提交的检索条件";
            await CoreClick(Navigation.Children.OfType<Button>().Single(b => b.Tag?.ToString() == "1"));
            await CoreClick(Navigation.Children.OfType<Button>().Single(b => b.Tag?.ToString() == "0"));
            AssertSmoke(page == 1 && release == version && ReferenceEquals(resultSource, WorkList.ItemsSource) && ((WorkVm)WorkList.SelectedItem).Id == selectedId, "返回成果发现重置了任务或选中项。");
            AssertSmoke(SearchText.Text == "尚未提交的检索条件", "返回成果发现丢失未提交输入。"); SearchText.Text = originalText;
            AssertSmoke(Math.Abs((SearchListScroll()?.VerticalOffset ?? 0) - listPosition) < 0.01 && Math.Abs(WorkDetailScroll.VerticalOffset - detailPosition) < 0.01, "返回成果发现没有恢复滚动位置。");
            YearFrom.Text = "9999"; await CoreClick(SearchButton);
            AssertSmoke(Banner.Visibility == Visibility.Visible && BannerText.Text.Contains("年份"), "未触发真实API的非法年份失败。");
            AssertSmoke(YearFrom.Text == "9999" && page == 1 && release == version && ReferenceEquals(resultSource, WorkList.ItemsSource) && ((WorkVm)WorkList.SelectedItem).Id == selectedId, "失败请求覆盖了上一成功结果或丢失输入。");
            string picture = "core-search-pagination-recovery.png"; CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, picture)); screenshots["searchPaginationRecovery"] = picture;
            YearFrom.Clear(); Banner.Visibility = Visibility.Collapsed;
            await CoreSearchPortalReturn(output, screenshots);
            ScholarFilter.SelectedIndex = 0; WorkType.SelectedIndex = 0; await Search(true); await CoreClick(NextPage);
            AssertSmoke(page == 1, "取消登录验收未定位到第二页。");
            // A separate anonymous client makes cancellation testable without logging out the synthetic owner.
            using var anonymous = new ApiClient(ServerAddress.Text);
            api = anonymous; account = null; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(0);
            await ShowDetail(((WorkVm)WorkList.SelectedItem).Id, release); CaptureSearchPosition();
            SearchText.Text = "取消登录前未提交的条件";
            int beforePage = page; long? beforeRelease = release; string beforeQuery = Query(false), beforeId = ((WorkVm)WorkList.SelectedItem).Id; object beforeSource = WorkList.ItemsSource;
            await CoreCancelSearchLogin(output, screenshots);
            AssertSmoke(ReferenceEquals(api, anonymous) && anonymous.Token == null && originalClient.Token != null && account == null, "取消登录替换/注销了原有客户端或科研会话。");
            AssertSmoke(page == beforePage && release == beforeRelease && Query(false) == beforeQuery && ReferenceEquals(beforeSource, WorkList.ItemsSource) && ((WorkVm)WorkList.SelectedItem).Id == beforeId, "取消登录丢失筛选、分页或选中成果。");
            SearchText.Text = originalText;
        }
        finally
        {
            api = originalClient; account = originalAccount; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount();
            if (Pages.SelectedIndex == 0 && WorkList.SelectedItem is WorkVm work) await ShowDetail(work.Id, release);
            busy = true;
        }
    }
    private async Task CoreSearchPortalReturn(string output, JsonObject screenshots)
    {
        // Choose a source-identified contributor explicitly; an unrecognized name must not become a person link.
        ScholarFilter.SelectedValue = "S1"; WorkType.SelectedIndex = 1; await Search(true);
        AssertSmoke(WorkList.Items.Count > 0, "缺少S1来源署名论文用于门户返回验收。");
        string selectedId = ((WorkVm)WorkList.SelectedItem).Id; string filters = Query(false); long? version = release; int beforePage = page;
        Exception? failure = null; bool seen = false; DateTime deadline = DateTime.UtcNow.AddSeconds(30); var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var portal = Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.Title == "学者公开门户" && w.IsVisible);
            if (portal == null) return;
            try { AssertSmoke(CoreControls<TextBlock>(portal).Any(t => t.Text.Contains("S1")), "门户没有显示点击的独立人物。"); string picture = "core-search-portal-return.png"; CoreCapture(portal, Path.Combine(Path.GetDirectoryName(output)!, picture)); screenshots["searchPortalReturn"] = picture; seen = true; portal.Close(); timer.Stop(); }
            catch (Exception ex) { failure = ex; portal.Close(); timer.Stop(); }
        };
        timer.Start();
        try
        {
            await CoreClick(CoreControls<Button>(DetailPanel).Single(b => AutomationProperties.GetAutomationId(b) == "ScholarPortal:S1"));
            while (!seen && failure == null) { if (DateTime.UtcNow > deadline) throw new TimeoutException("门户返回未完成。"); await Task.Delay(100); }
        }
        finally { timer.Stop(); }
        if (failure != null) throw failure;
        AssertSmoke(page == beforePage && release == version && Query(false) == filters && ((WorkVm)WorkList.SelectedItem).Id == selectedId, "门户返回改变了检索任务。");
    }
    private async Task CoreCancelSearchLogin(string output, JsonObject screenshots)
    {
        bool seen = false; var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        timer.Tick += (_, _) =>
        {
            var login = Application.Current.Windows.OfType<LoginWindow>().FirstOrDefault(w => w.IsVisible); if (login == null) return;
            seen = true; login.Close(); timer.Stop();
        };
        timer.Start(); try { await CoreClick(SessionButton); } finally { timer.Stop(); }
        AssertSmoke(seen, "取消登录没有经过真实登录窗口。");
        string picture = "core-search-login-cancel.png"; CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, picture)); screenshots["searchLoginCancel"] = picture;
    }
}
