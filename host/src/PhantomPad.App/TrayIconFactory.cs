using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;
using PhantomPad.Windows.Runtime;

namespace PhantomPad.App;

internal static class TrayIconFactory
{
    public static Dictionary<HostRuntimeState, Icon> CreateStateIcons() => new()
    {
        [HostRuntimeState.Idle] = CreateIcon(Color.FromArgb(120, 128, 138)),
        [HostRuntimeState.Listening] = CreateIcon(Color.FromArgb(52, 132, 235)),
        [HostRuntimeState.Connected] = CreateIcon(Color.FromArgb(46, 184, 92)),
        [HostRuntimeState.Error] = CreateIcon(Color.FromArgb(220, 53, 69)),
    };

    public static Icon CreateIcon(Color fillColor)
    {
        using var bitmap = new Bitmap(16, 16);
        using (Graphics g = Graphics.FromImage(bitmap))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);

            using var outerBrush = new SolidBrush(fillColor);
            using var borderPen = new Pen(Color.FromArgb(230, 255, 255, 255), 1.2f);
            g.FillEllipse(outerBrush, 1, 1, 13, 13);
            g.DrawEllipse(borderPen, 1, 1, 13, 13);

            using var dotBrush = new SolidBrush(Color.White);
            g.FillEllipse(dotBrush, 4, 6, 3, 3);
            g.FillEllipse(dotBrush, 9, 6, 3, 3);
        }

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
