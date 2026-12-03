using System.Windows;
using System.Windows.Controls;
using System.Windows.Automation;

namespace AcademicDesktop;

internal sealed class RequestEditor : Window
{
    private readonly StackPanel fields = new();
    private readonly TextBlock error = new() { TextWrapping = TextWrapping.Wrap };
    private bool saving;
    public Func<Task>? SaveAction { get; set; }
    public RequestEditor(Window owner, string title, string description, bool editable, string saveLabel = "保存草稿 / 补充资料")
    {
        Owner = owner; Icon = owner.Icon; Title = title; Width = 600; Height = 740;
        Style = (Style)owner.FindResource(typeof(Window));
        MaxHeight = SystemParameters.WorkArea.Height - 40; MaxWidth = SystemParameters.WorkArea.Width - 40;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        var panel = new StackPanel { Margin = new Thickness(24) };
        panel.Children.Add(new TextBlock { Text = description, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 16) });
        panel.Children.Add(fields); panel.Children.Add(error);
        AutomationProperties.SetAutomationId(error, "RequestError");
        var buttons = new WrapPanel { Margin = new Thickness(0, 12, 0, 0) };
        var save = new Button { Content = saveLabel, Visibility = editable ? Visibility.Visible : Visibility.Collapsed };
        AutomationProperties.SetAutomationId(save, "SaveRequest");
        var close = new Button { Content = editable ? "取消" : "关闭", IsCancel = true };
        close.Click += (_, _) => Close();
        buttons.Children.Add(save); buttons.Children.Add(close); panel.Children.Add(buttons);
        save.Click += async (_, _) =>
        {
            if (saving || !editable || SaveAction == null) return;
            saving = true; panel.IsEnabled = false; error.Text = "";
            try { await SaveAction(); saving = false; DialogResult = true; }
            catch (Exception ex) { error.Text = ex.Message; }
            finally { saving = false; panel.IsEnabled = true; }
        };
        Closing += (_, e) => { if (saving) e.Cancel = true; };
        Content = new ScrollViewer { Content = panel, Background = Background, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
    }
    public TextBox TextField(string title, string value, int maxLength, bool editable, bool multiline = false)
    {
        var input = new TextBox { Text = value, MaxLength = maxLength, IsReadOnly = !editable, Height = multiline ? 90 : 36,
            VerticalContentAlignment = multiline ? VerticalAlignment.Top : VerticalAlignment.Center,
            AcceptsReturn = multiline, TextWrapping = TextWrapping.Wrap, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        AddField(title, input); return input;
    }
    public void AddField(string title, Control field)
    {
        AutomationProperties.SetName(field, title);
        fields.Children.Add(new TextBlock { Text = title, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 4, 0, 4) });
        field.Margin = new Thickness(0, 0, 0, 10); fields.Children.Add(field);
    }
}
