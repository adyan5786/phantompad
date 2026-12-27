using System.Drawing;
using System.Windows.Forms;

namespace PhantomPad.App;

internal static class DesignTokens
{
    public static readonly Color Bg = ColorTranslator.FromHtml("#101112");
    public static readonly Color Surface = ColorTranslator.FromHtml("#17181A");
    public static readonly Color SurfaceRaised = ColorTranslator.FromHtml("#1F2124");
    public static readonly Color Outline = ColorTranslator.FromHtml("#2C2E32");
    public static readonly Color Accent = ColorTranslator.FromHtml("#DC2626");
    public static readonly Color OnAccent = ColorTranslator.FromHtml("#FFFFFF");
    public static readonly Color TextPrimary = ColorTranslator.FromHtml("#EDEBE6");
    public static readonly Color TextSecondary = ColorTranslator.FromHtml("#A29F98");
    public static readonly Color TextMuted = ColorTranslator.FromHtml("#85827C");
    public static readonly Color Success = ColorTranslator.FromHtml("#86C58A");
    public static readonly Color Warning = ColorTranslator.FromHtml("#E3AD45");
    public static readonly Color Error = ColorTranslator.FromHtml("#FF8A84");
    public static readonly Color Transparent = Color.Transparent;

    public const int CornerRadiusPx = 6;
    public const int OutlineWidthPx = 1;
    public const int Space1 = 8;
    public const int Space2 = 16;
    public const int Space3 = 24;

    public const float FontSizeSmall = 9f;
    public const float FontSizeBody = 10f;
    public const float FontSizeSubheading = 12f;
    public const float FontSizeHeading = 16f;

    public static readonly string FontFamilyName = ResolveFontFamily();

    public static Font CreateFont(float sizePt, FontStyle style = FontStyle.Regular) =>
        new(FontFamilyName, sizePt, style, GraphicsUnit.Point);

    public static System.Windows.Media.SolidColorBrush CreateWpfBrush(byte r, byte g, byte b)
    {
        var brush = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(r, g, b));
        brush.Freeze();
        return brush;
    }

    public static void ApplyFormTheme(Form form)
    {
        form.BackColor = Bg;
        form.ForeColor = TextPrimary;
        form.Font = CreateFont(FontSizeBody);
    }

    public static void StylePrimaryButton(Button button)
    {
        button.FlatStyle = FlatStyle.Flat;
        button.BackColor = Accent;
        button.ForeColor = OnAccent;
        button.FlatAppearance.BorderColor = Accent;
        button.FlatAppearance.BorderSize = OutlineWidthPx;
        button.Font = CreateFont(FontSizeBody, FontStyle.Bold);
        button.Padding = new Padding(Space1, Space1 / 2, Space1, Space1 / 2);
        button.Margin = new Padding(0, 0, Space1, 0);
    }

    public static void StyleSecondaryButton(Button button)
    {
        button.FlatStyle = FlatStyle.Flat;
        button.BackColor = SurfaceRaised;
        button.ForeColor = TextPrimary;
        button.FlatAppearance.BorderColor = Outline;
        button.FlatAppearance.BorderSize = OutlineWidthPx;
        button.Font = CreateFont(FontSizeBody);
        button.Padding = new Padding(Space1, Space1 / 2, Space1, Space1 / 2);
        button.Margin = new Padding(0, 0, Space1, 0);
    }

    public static void StyleInput(Control control)
    {
        control.BackColor = Surface;
        control.ForeColor = TextPrimary;
        control.Font = CreateFont(FontSizeBody);
    }

    public static void StyleListView(ListView listView)
    {
        listView.BackColor = Surface;
        listView.ForeColor = TextPrimary;
        listView.BorderStyle = BorderStyle.FixedSingle;
        listView.Font = CreateFont(FontSizeBody);
    }

    public static void StyleSecondaryLabel(Label label)
    {
        label.ForeColor = TextSecondary;
        label.Font = CreateFont(FontSizeBody);
    }

    public static void StylePrimaryLabel(Label label, float sizePt = FontSizeBody, FontStyle style = FontStyle.Regular)
    {
        label.ForeColor = TextPrimary;
        label.Font = CreateFont(sizePt, style);
    }

    public static void StyleAccentLabel(Label label, float sizePt = FontSizeHeading, FontStyle style = FontStyle.Bold)
    {
        label.ForeColor = Accent;
        label.Font = CreateFont(sizePt, style);
    }

    private static string ResolveFontFamily()
    {
        foreach (FontFamily family in FontFamily.Families)
        {
            if (string.Equals(family.Name, "Segoe UI Variable", StringComparison.OrdinalIgnoreCase))
                return family.Name;
        }

        return "Segoe UI";
    }
}
