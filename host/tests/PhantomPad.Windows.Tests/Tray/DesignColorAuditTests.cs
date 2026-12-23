using System.Text.RegularExpressions;
using Xunit;

namespace PhantomPad.Windows.Tests.Tray;

public sealed class DesignColorAuditTests
{
    private static readonly HashSet<string> AllowedTokenFiles = new(StringComparer.OrdinalIgnoreCase)
    {
        "DesignTokens.cs",
        "Themes/Colors.xaml",
    };

    private static readonly Regex ForbiddenColorPattern = new(
        @"#[0-9a-fA-F]{6,8}\b|FromHtml\s*\(|FromRgb\s*\(|FromArgb\s*\(|\bBrushes\.|\bColors\.(?!xaml\b)",
        RegexOptions.Compiled);

    private static readonly Regex CsBlockComment = new(@"/\*[\s\S]*?\*/", RegexOptions.Compiled);
    private static readonly Regex CsLineComment = new(@"//.*", RegexOptions.Compiled);
    private static readonly Regex XmlComment = new(@"<!--[\s\S]*?-->", RegexOptions.Compiled);

    [Fact]
    public void HostUiFilesUseCentralDesignTokens()
    {
        string repoRoot = FindRepoRoot();
        string appDir = Path.Combine(repoRoot, "host", "src", "PhantomPad.App");
        Assert.True(Directory.Exists(appDir), $"Expected directory {appDir}");

        var violations = new List<string>();
        foreach (string file in Directory.EnumerateFiles(appDir, "*.*", SearchOption.AllDirectories))
        {
            string relFromApp = Path.GetRelativePath(appDir, file).Replace('\\', '/');
            if (relFromApp.StartsWith("bin/", StringComparison.OrdinalIgnoreCase) ||
                relFromApp.StartsWith("obj/", StringComparison.OrdinalIgnoreCase))
                continue;

            string ext = Path.GetExtension(file);
            if (!string.Equals(ext, ".cs", StringComparison.OrdinalIgnoreCase) &&
                !string.Equals(ext, ".xaml", StringComparison.OrdinalIgnoreCase))
                continue;

            if (AllowedTokenFiles.Contains(relFromApp))
                continue;

            string content = File.ReadAllText(file);
            string stripped = string.Equals(ext, ".xaml", StringComparison.OrdinalIgnoreCase)
                ? XmlComment.Replace(content, string.Empty)
                : CsBlockComment.Replace(content, string.Empty);

            string[] lines = stripped.Split('\n');
            for (int i = 0; i < lines.Length; i++)
            {
                string code = string.Equals(ext, ".cs", StringComparison.OrdinalIgnoreCase)
                    ? CsLineComment.Replace(lines[i], string.Empty)
                    : lines[i];

                Match match = ForbiddenColorPattern.Match(code);
                if (match.Success)
                    violations.Add($"host/src/PhantomPad.App/{relFromApp}:{i + 1}: {match.Value}");
            }
        }

        Assert.True(
            violations.Count == 0,
            "Hard-coded color literals found outside DesignTokens/Themes/Colors.xaml:\n" + string.Join("\n", violations));
    }

    private static string FindRepoRoot()
    {
        DirectoryInfo? dir = new(AppContext.BaseDirectory);
        while (dir is not null)
        {
            if (File.Exists(Path.Combine(dir.FullName, "CODEMAP.md")))
                return dir.FullName;
            dir = dir.Parent;
        }

        throw new InvalidOperationException($"Could not locate repo root (CODEMAP.md) from {AppContext.BaseDirectory}");
    }
}
