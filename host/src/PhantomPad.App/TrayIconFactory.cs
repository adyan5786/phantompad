using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;
using PhantomPad.Windows.Runtime;

namespace PhantomPad.App;

internal static class TrayIconFactory
{
    public static readonly int[] SupportedSizes = [16, 20, 24, 32];

    public static Dictionary<HostRuntimeState, Icon> CreateStateIcons(int size = 16) => new()
    {
        [HostRuntimeState.Idle] = CreateIcon(HostRuntimeState.Idle, size),
        [HostRuntimeState.Listening] = CreateIcon(HostRuntimeState.Listening, size),
        [HostRuntimeState.Connected] = CreateIcon(HostRuntimeState.Connected, size),
        [HostRuntimeState.Error] = CreateIcon(HostRuntimeState.Error, size),
    };

    public static Icon CreateIcon(HostRuntimeState state, int size = 16)
    {
        if (Array.IndexOf(SupportedSizes, size) < 0)
            throw new ArgumentOutOfRangeException(nameof(size), size, "Supported icon sizes are 16, 20, 24, and 32 px.");

        using var bitmap = new Bitmap(size, size);
        using (Graphics g = Graphics.FromImage(bitmap))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(DesignTokens.Transparent);

            float scale = size / 24f;
            float stroke = Math.Max(1.5f, 2f * scale);

            Color strokeColor = state switch
            {
                HostRuntimeState.Idle => DesignTokens.TextSecondary,
                HostRuntimeState.Listening => DesignTokens.Accent,
                HostRuntimeState.Connected => DesignTokens.Accent,
                HostRuntimeState.Error => DesignTokens.Error,
                _ => DesignTokens.TextSecondary,
            };

            DrawGamepadIcon(g, scale, stroke, strokeColor, filled: state == HostRuntimeState.Connected, showErrorDot: state == HostRuntimeState.Error);
        }

        return BitmapToIcon(bitmap);
    }

    public static Icon CreateAppIcon(int size = 32)
    {
        using var bitmap = new Bitmap(size, size);
        using (Graphics g = Graphics.FromImage(bitmap))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(DesignTokens.Transparent);

            float scale = size / 24f;
            float stroke = Math.Max(1.5f, 2f * scale);

            using (GraphicsPath bgPath = CreateRoundedRectPath(1f * scale, 1f * scale, 22f * scale, 22f * scale, 5f * scale))
            using (var bgBrush = new SolidBrush(DesignTokens.Bg))
            {
                g.FillPath(bgBrush, bgPath);
            }

            DrawGamepadIcon(g, scale, stroke, DesignTokens.Accent, filled: false, showErrorDot: false);
        }

        return BitmapToIcon(bitmap);
    }

    private static void DrawGamepadIcon(
        Graphics g,
        float scale,
        float stroke,
        Color color,
        bool filled,
        bool showErrorDot)
    {
        using var pen = new Pen(color, stroke)
        {
            StartCap = LineCap.Round,
            EndCap = LineCap.Round,
            LineJoin = LineJoin.Round,
        };

        // Small signal arc above the gamepad.
        g.DrawArc(pen, 7.5f * scale, 2.5f * scale, 9f * scale, 6f * scale, -135f, 90f);

        // Rounded gamepad body.
        RectangleF body = new(3f * scale, 8.5f * scale, 18f * scale, 11.5f * scale);
        using GraphicsPath bodyPath = CreateRoundedRectPath(body.X, body.Y, body.Width, body.Height, 5f * scale);

        if (filled)
        {
            using var fillBrush = new SolidBrush(color);
            g.FillPath(fillBrush, bodyPath);
            g.DrawPath(pen, bodyPath);

            using var detailBrush = new SolidBrush(DesignTokens.OnAccent);
            float dotSize = 2.4f * scale;
            g.FillEllipse(detailBrush, 7.2f * scale, 13.0f * scale, dotSize, dotSize);
            g.FillEllipse(detailBrush, 14.4f * scale, 13.0f * scale, dotSize, dotSize);
        }
        else
        {
            g.DrawPath(pen, bodyPath);

            using var dotBrush = new SolidBrush(color);
            float dotSize = 2.2f * scale;
            g.FillEllipse(dotBrush, 7.3f * scale, 13.1f * scale, dotSize, dotSize);
            g.FillEllipse(dotBrush, 14.5f * scale, 13.1f * scale, dotSize, dotSize);
        }

        if (showErrorDot)
        {
            float errSize = 5.5f * scale;
            using var errBrush = new SolidBrush(DesignTokens.Error);
            g.FillEllipse(errBrush, 17.5f * scale, 2f * scale, errSize, errSize);
        }
    }

    private static GraphicsPath CreateRoundedRectPath(float x, float y, float width, float height, float radius)
    {
        float d = Math.Min(radius * 2f, Math.Min(width, height));
        var path = new GraphicsPath();
        path.AddArc(x, y, d, d, 180, 90);
        path.AddArc(x + width - d, y, d, d, 270, 90);
        path.AddArc(x + width - d, y + height - d, d, d, 0, 90);
        path.AddArc(x, y + height - d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }

    private static Icon BitmapToIcon(Bitmap bitmap)
    {
        nint hIcon = bitmap.GetHicon();
        try
        {
            using Icon temp = Icon.FromHandle(hIcon);
            return (Icon)temp.Clone();
        }
        finally
        {
            _ = DestroyIcon(hIcon);
        }
    }

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool DestroyIcon(nint hIcon);
}
