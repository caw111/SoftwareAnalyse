using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async Task CoreVerifyOpenAlexForm(ApiClient reviewer, string suffix, string output, JsonObject screenshots)
    {
        AssertSmoke(ServerEndpoint.IsLocalDemo(ServerAddress.Text), "OpenAlex表单验收只允许本机API。");
        var originalClient = api; var originalAccount = account?.DeepClone(); int originalPage = Pages.SelectedIndex;
        string query = "native-openalex-" + suffix, createdId = "";
        async Task SelectSource(string id)
        {
            busy = false;
            try { await SelectCrawlSmokeSource(id); }
            finally { busy = true; }
        }
        async Task CaptureForm(string name, bool bottom)
        {
            if (bottom) CrawlCreateButton.BringIntoView(); else CrawlContentScroll.ScrollToTop();
            await FlushWorkspaceLayout();
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, name + ".png")); screenshots[name] = name + ".png";
        }
        void AssertResetText()
        {
            AssertSmoke(new[] { CrawlDoi, CrawlIssn, CrawlQuery, CrawlPublicationFrom, CrawlPublicationTo }.All(box => box.Text.Length == 0)
                && crawlParentTaskId == null && crawlParentSourceId == null && SelectedTag(CrawlMode) == "BOUNDED", "来源切换没有清空旧范围、父任务或采集方式。");
        }
        void AssertUnstarted(JsonNode task)
        {
            AssertSmoke(task.Text("sourceId") == "openalex" && task.Text("state") == "PENDING" && !task.Flag("runnable") && !task.Flag("stopRequested")
                && task.Number("attempt") == 0 && task.Number("received") == 0 && task.Number("committedPages") == 0 && task.Number("publicationRevision") == 0,
                "创建或来源切换意外启动了OpenAlex任务。");
            AssertSmoke(task["pages"] is JsonArray pages && pages.Count == 0 && task["logs"]!.Items().All(log => log.Text("action") == "CREATE"), "未启动任务已有原始页或执行动作。");
        }
        try
        {
            api = reviewer; account = await reviewer.Get("api/auth/me"); ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); SwitchPage(7); AdminCatalogTabs.SelectedIndex = 0;
            await LoadCrawlOverview(); CrawlAutoRefresh.IsChecked = false; CrawlTaskFormExpander.IsExpanded = true;
            await FlushWorkspaceLayout();
            CoreControls<Expander>(CrawlTaskFormExpander).Single(expander => Equals(expander.Header, "高级条件与处理预算")).IsExpanded = true;
            AssertSmoke((CrawlSource.SelectedItem as CrawlSourceVm)?.Id == "crossref", "新采集表单未从Crossref基准来源开始。");
            CrawlDoi.Text = "10.5555/stale-openalex-" + suffix; CrawlIssn.Text = "1234-567X"; CrawlQuery.Text = "旧Crossref范围";
            CrawlPublicationFrom.Text = "2018"; CrawlPublicationTo.Text = "2020"; CrawlMode.SelectedIndex = 1;
            await SelectSource("openalex"); AssertResetText();
            var source = RequireCrawlSource();
            AssertSmoke(source.IsOpenAlex && source.IsApi && !source.IsBatch && source.Data.Flag("enabled") && !source.SupportsIncremental && source.SupportsSchedule,
                "OpenAlex来源缺失、未启用或错误声明窗口/计划能力。");
            AssertSmoke(CrawlQueryScope.Visibility == Visibility.Visible && CrawlPublicationRange.Visibility == Visibility.Visible && CrawlQueryLabel.Text.Contains("OpenAlex")
                && CrawlCrossrefScope.Visibility == Visibility.Collapsed && CrawlBatchScope.Visibility == Visibility.Collapsed,
                "OpenAlex没有显示共享关键词/出版年，或混入Crossref/公告范围。");
            AssertSmoke(!CrawlMode.IsEnabled && !CrawlIncrementalMode.IsEnabled && CrawlScheduleEnabled.IsEnabled == source.Data.Flag("apiKeyConfigured") && CrawlScheduleEnabled.IsChecked == false
                && CrawlScheduleFields.Visibility == Visibility.Visible && CrawlScheduleQueryScope.Visibility == Visibility.Visible && CrawlScheduleIssnScope.Visibility == Visibility.Collapsed
                && CrawlBudgetNote.Text.Contains("整数倍"), "OpenAlex 未按密钥状态展示关键词计划，或缺少整页预算说明。");
            // Hidden fields from another source must never enter this source's request.
            CrawlDoi.Text = "10.5555/hidden-crossref-" + suffix; CrawlIssn.Text = "1234-567X";
            CrawlFromDate.SelectedDate = new DateTime(2020, 2, 3); CrawlUntilDate.SelectedDate = new DateTime(2020, 2, 5);
            CrawlQuery.Text = "  " + query + "  "; CrawlPublicationFrom.Text = "2021"; CrawlPublicationTo.Text = "2025";
            CrawlMaxRecords.Text = "3"; CrawlPageSize.Text = "2"; CrawlMaxPages.Text = "2";
            await FlushWorkspaceLayout();
            AssertSmoke(CrawlQuery.IsVisible && CrawlPublicationFrom.IsVisible && CrawlPublicationTo.IsVisible && !CrawlDoi.IsVisible && !CrawlIssn.IsVisible && !CrawlFromDate.IsVisible && !CrawlUntilDate.IsVisible,
                "OpenAlex范围控件的实际可见性不正确。");
            var before = await reviewer.Get("api/admin/crawl/tasks?page=0&size=20");
            var beforeIds = before["items"]!.Items().Select(task => task.Text("id")).ToArray(); object? oldRows = CrawlTasks.ItemsSource; var oldDetail = crawlSelectedDetail;
            await CoreClick(CrawlCreateButton);
            var rejected = await reviewer.Get("api/admin/crawl/tasks?page=0&size=20");
            AssertSmoke(Banner.Visibility == Visibility.Visible && BannerText.Text.Contains("整数倍") && StatusText.Text.StartsWith("操作未完成", StringComparison.Ordinal)
                && rejected.Number("total") == before.Number("total") && rejected["items"]!.Items().Select(task => task.Text("id")).SequenceEqual(beforeIds)
                && ReferenceEquals(oldRows, CrawlTasks.ItemsSource) && ReferenceEquals(oldDetail, crawlSelectedDetail), "3条预算/2条每页没有拒绝，或错误创建/替换任务。");
            await CaptureForm("core-openalex-reject-partial-page", true);
            CrawlMaxRecords.Text = "4"; await CoreClick(CrawlCreateButton);
            AssertSmoke(Banner.Visibility == Visibility.Visible && BannerText.Text.Contains("采集任务已创建") && CrawlTasks.SelectedItem is CrawlTaskVm && crawlSelectedDetail != null,
                "OpenAlex有界表单没有通过原生创建按钮成功提交：" + BannerText.Text);
            await CaptureForm("core-openalex-form-top", false); await CaptureForm("core-openalex-form-bottom", true);
            createdId = crawlSelectedDetail!.Text("id"); var createdTask = await reviewer.Get("api/admin/crawl/tasks/" + createdId); AssertUnstarted(createdTask);
            var after = await reviewer.Get("api/admin/crawl/tasks?page=0&size=20");
            AssertSmoke(after.Number("total") == before.Number("total") + 1 && !beforeIds.Contains(createdId) && createdTask.Text("mode") == "BOUNDED"
                && createdTask.Text("queryText") == query && createdTask.Number("fromPublicationYear") == 2021 && createdTask.Number("toPublicationYear") == 2025
                && createdTask.Number("maxRecords") == 4 && createdTask.Number("pageSize") == 2 && createdTask.Number("maxPages") == 2 && createdTask.Text("nextCursor") == "*", "OpenAlex创建的关键词、年份或整页参数不正确。");
            AssertSmoke(new[] { "doi", "issn", "fromDate", "untilDate", "batchId", "parentTaskId" }.All(key => createdTask.Text(key).Length == 0)
                && CrawlRawPages.Items.Count == 0 && crawlRawDetail == null && CrawlRawPreview.Text.Length == 0 && CrawlRawPreview.Visibility == Visibility.Collapsed,
                "隐藏的Crossref范围混入OpenAlex任务，或未启动时已有原文预览。");
            AssertSmoke(CrawlStart.IsEnabled && !CrawlOpenCatalog.IsEnabled && CrawlTaskSummary.Text.Contains(query) && CrawlTaskSummary.Text.Contains("2021") && CrawlTaskSummary.Text.Contains("2025"), "未启动任务详情没有显示OpenAlex实际范围。");
            CrawlTaskSummary.BringIntoView(); await FlushWorkspaceLayout();
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-openalex-pending-detail.png")); screenshots["core-openalex-pending-detail"] = "core-openalex-pending-detail.png";
            CrawlSettingsExpander.IsExpanded = true; CrawlContentScroll.ScrollToEnd(); await FlushWorkspaceLayout();
            CoreCapture(this, Path.Combine(Path.GetDirectoryName(output)!, "core-openalex-schedule-disabled.png")); screenshots["core-openalex-schedule-disabled"] = "core-openalex-schedule-disabled.png";
            await SelectSource("crossref"); AssertResetText();
            AssertSmoke(CrawlCrossrefScope.Visibility == Visibility.Visible && CrawlQueryScope.Visibility == Visibility.Visible && CrawlPublicationRange.Visibility == Visibility.Visible
                && CrawlBatchScope.Visibility == Visibility.Collapsed && CrawlMode.IsEnabled && CrawlIncrementalMode.IsEnabled && CrawlScheduleEnabled.IsEnabled && CrawlScheduleFields.Visibility == Visibility.Visible
                && CrawlFromDate.SelectedDate == DateTime.UtcNow.Date.AddDays(-6) && CrawlUntilDate.SelectedDate == DateTime.UtcNow.Date,
                "返回Crossref没有恢复窗口/计划控件，或仍保留OpenAlex及隐藏日期范围。");
            await CaptureForm("core-openalex-return-crossref-top", false); await CaptureForm("core-openalex-return-crossref-bottom", true);
            CrawlDoi.Text = "10.5555/stale-before-batch-" + suffix; CrawlIssn.Text = "1234-567X"; CrawlQuery.Text = "公告切换前旧关键词";
            CrawlPublicationFrom.Text = "2017"; CrawlPublicationTo.Text = "2019"; CrawlMode.SelectedIndex = 1;
            await SelectSource("most-awards"); AssertResetText();
            AssertSmoke(CrawlBatchScope.Visibility == Visibility.Visible && CrawlBatch.SelectedItem is CrawlBatchVm && CrawlCrossrefScope.Visibility == Visibility.Collapsed
                && CrawlQueryScope.Visibility == Visibility.Collapsed && CrawlPublicationRange.Visibility == Visibility.Collapsed && !CrawlMode.IsEnabled && !CrawlIncrementalMode.IsEnabled
                && !CrawlScheduleEnabled.IsEnabled && CrawlScheduleEnabled.IsChecked == false && CrawlScheduleFields.Visibility == Visibility.Collapsed,
                "公告切换没有隐藏API关键词/出版年，或错误保留增量/计划能力。");
            AssertSmoke((CrawlBatch.SelectedItem as CrawlBatchVm)?.Id == "most-natural-science-2023", "已有的 2023 年度默认批次发生变化。");
            const string olderBatch = "most-natural-science-2020";
            CrawlBatch.SelectedItem = CrawlBatch.Items.OfType<CrawlBatchVm>().Single(batch => batch.Id == olderBatch);
            await FlushWorkspaceLayout();
            await CaptureForm("core-openalex-return-batch-top", false); await CaptureForm("core-openalex-return-batch-bottom", true);
            await CoreClick(CrawlCreateButton);
            var awardTask = await reviewer.Get("api/admin/crawl/tasks/" + crawlSelectedDetail!.Text("id"));
            AssertSmoke(awardTask.Text("batchId") == olderBatch && awardTask.Text("sourceId") == "most-awards"
                && awardTask.Text("state") == "PENDING" && !awardTask.Flag("runnable") && awardTask.Number("committedPages") == 0,
                "选择 2020 年度后未保存相应批次，或任务被意外启动。");
            AssertUnstarted(await reviewer.Get("api/admin/crawl/tasks/" + createdId));
        }
        finally
        {
            api = originalClient; account = originalAccount; ClearPrivateViews(); ConfigureWorkspace(); UpdateAccount(); if (CanAccessPage(originalPage)) SwitchPage(originalPage); busy = true;
        }
    }
}
