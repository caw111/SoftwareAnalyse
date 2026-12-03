using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;

namespace AcademicDesktop;

public partial class MainWindow
{
    private async void AuthorizationGovernanceClick(object sender, RoutedEventArgs e) => await Run(async () =>
    {
        RequireAccount("ADMIN");
        var search = new RequestEditor(this, "查找关联授权", "按账号ID、门户ID、账号名或姓名查找当前门户授权。解除后须重新经过申请审核才能获得管理权。", true, "查找"); var query = search.TextField("账号或门户查询", "", 100, true); JsonNode? found = null;
        search.SaveAction = async () => found = await api.Get("api/admin/authorizations?q=" + Uri.EscapeDataString(query.Text.Trim()) + "&size=100"); if (search.ShowDialog() != true || found == null) return;
        var choose = new RequestEditor(this, "选择关联账号", $"找到 {found.Number("total")} 条，最多显示前100条；结果过多请返回缩小查询。", true, "核对绑定");
        var users = new ComboBox { ItemsSource = found["items"]!.Items().Select(u => new ReferenceItem(u.Text("id"), u.Text("displayName") + " · " + u.Text("username") + " · " + u.Text("scholarId"))).ToList(), DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0 }; choose.AddField("当前门户管理账号", users); string userId = "";
        choose.SaveAction = () => { userId = SelectedId(users); if (userId == "") throw new InvalidOperationException("未选择账号，请返回缩小查询。"); return Task.CompletedTask; }; if (choose.ShowDialog() != true) return;
        var data = await api.Get("api/admin/authorizations/" + userId); var portal = data["portal"]!.Items().SingleOrDefault(); if (portal == null) throw new InvalidOperationException("门户关联已变化，请重新查找。");
        var form = new RequestEditor(this, "核验并纠正关联", "账号：" + userId + "\n门户：" + portal.Text("name") + " · " + portal.Text("scholarId") + "\n解除门户将归档该账号全部已确认成果的私人说明，再移除关联。公共题录和其他人的贡献保留，科研身份不随门户解除而改变。", true, "执行关联纠正");
        var action = new ComboBox { ItemsSource = new[] { new ReferenceItem("REVOKE_OUTCOME", "撤销单项成果确认"), new ReferenceItem("UNBIND_PORTAL", "解除门户管理授权") }, DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0 }; form.AddField("治理动作", action);
        var outcomes = data["outcomes"]!.Items().ToList(); var work = new ComboBox { ItemsSource = outcomes.Select(w => new ReferenceItem(w.Number("bindingId").ToString(), w.Text("title") + " · " + w.Text("workId"))).ToList(), DisplayMemberPath = "Name", SelectedValuePath = "Id", SelectedIndex = 0 }; form.AddField("待撤销的成果确认（解除门户时忽略）", work);
        var acknowledge = new CheckBox { Content = "已核对全部关联，确认解除门户并归档本账号的成果说明" }; form.AddField("解除门户范围核验", acknowledge);
        var reason = form.TextField("核验依据与处理原因 *", "", 2000, true, true); var url = form.TextField("核验证据页面 *", "", 2048, true); string? signature = null, requestKey = null;
        form.SaveAction = async () =>
        {
            string operation = SelectedId(action); var outcome = outcomes.FirstOrDefault(w => w.Number("bindingId").ToString() == SelectedId(work)); if (operation == "REVOKE_OUTCOME" && outcome == null) throw new InvalidOperationException("请选择当前确认成果。"); if (operation == "UNBIND_PORTAL" && acknowledge.IsChecked != true) throw new InvalidOperationException("请先核对并勾选解除门户的处理范围。");
            long binding = operation == "UNBIND_PORTAL" ? portal.Number("bindingId") : outcome!.Number("bindingId"); string next = operation + binding + reason.Text + url.Text; if (next != signature) { signature = next; requestKey = Guid.NewGuid().ToString("N"); }
            await api.Post("api/admin/authorizations/" + userId, new { requestKey, action = operation, bindingId = binding, annotationVersion = operation == "REVOKE_OUTCOME" ? (int?)outcome!.Number("annotationVersion") : null, reason = reason.Text, evidenceUrl = url.Text.Trim() });
        };
        if (form.ShowDialog() == true) ShowMessage("关联已纠正。原有个人说明已归档，本人可从失效成果入口查看处理依据。");
    });
}
