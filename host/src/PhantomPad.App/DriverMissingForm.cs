using System.Diagnostics;
using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.Resources;

namespace PhantomPad.App;

internal sealed class DriverMissingForm : Form
{
    public DriverMissingForm()
    {
        Text = AppStrings.DriverMissingWindowTitle;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(480, 272);
        Icon = TrayIconFactory.CreateAppIcon(32);
        DesignTokens.ApplyFormTheme(this);

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(DesignTokens.Space2),
            ColumnCount = 1,
            RowCount = 4,
        };
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        var badgeLabel = new Label
        {
            AutoSize = true,
            Text = AppStrings.DriverMissingBadge,
            BackColor = DesignTokens.SurfaceRaised,
            ForeColor = DesignTokens.Warning,
            Font = DesignTokens.CreateFont(DesignTokens.FontSizeSmall, FontStyle.Bold),
            Padding = new Padding(DesignTokens.Space1, 4, DesignTokens.Space1, 4),
            Margin = new Padding(0, 0, 0, DesignTokens.Space1),
        };

        var headingLabel = new Label
        {
            AutoSize = true,
            Text = AppStrings.DriverMissingHeading,
            Margin = new Padding(0, 0, 0, DesignTokens.Space1),
        };
        DesignTokens.StylePrimaryLabel(headingLabel, DesignTokens.FontSizeHeading, FontStyle.Bold);

        var bodyPanel = new Panel
        {
            Dock = DockStyle.Fill,
            BackColor = DesignTokens.Surface,
            Padding = new Padding(DesignTokens.Space2),
            Margin = new Padding(0, 0, 0, DesignTokens.Space2),
        };
        bodyPanel.Paint += (_, e) =>
        {
            using var pen = new Pen(DesignTokens.Outline, DesignTokens.OutlineWidthPx);
            e.Graphics.DrawRectangle(pen, 0, 0, bodyPanel.Width - 1, bodyPanel.Height - 1);
        };

        var bodyLabel = new Label
        {
            Dock = DockStyle.Fill,
            Text = AppStrings.DriverMissingBody,
            ForeColor = DesignTokens.TextPrimary,
            Font = DesignTokens.CreateFont(DesignTokens.FontSizeBody),
        };
        bodyPanel.Controls.Add(bodyLabel);

        var buttons = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            FlowDirection = FlowDirection.RightToLeft,
            AutoSize = true,
            WrapContents = false,
            Margin = new Padding(0),
        };

        var closeButton = new Button
        {
            Text = AppStrings.DriverMissingCloseButton,
            AutoSize = true,
            DialogResult = DialogResult.OK,
        };
        DesignTokens.StylePrimaryButton(closeButton);
        closeButton.Margin = new Padding(0);
        closeButton.Click += (_, _) => Close();

        var downloadButton = new Button
        {
            Text = AppStrings.DriverMissingOpenDownloadButton,
            AutoSize = true,
        };
        DesignTokens.StyleSecondaryButton(downloadButton);
        downloadButton.Margin = new Padding(0, 0, DesignTokens.Space1, 0);
        downloadButton.Click += (_, _) => OpenDownloadPage();

        buttons.Controls.Add(closeButton);
        buttons.Controls.Add(downloadButton);

        root.Controls.Add(badgeLabel, 0, 0);
        root.Controls.Add(headingLabel, 0, 1);
        root.Controls.Add(bodyPanel, 0, 2);
        root.Controls.Add(buttons, 0, 3);

        Controls.Add(root);
        AcceptButton = closeButton;
        CancelButton = closeButton;
    }

    private static void OpenDownloadPage()
    {
        try
        {
            Process.Start(new ProcessStartInfo
            {
                FileName = AppStrings.DriverMissingDownloadUrl,
                UseShellExecute = true,
            });
        }
        catch (Exception)
        {
        }
    }
}
