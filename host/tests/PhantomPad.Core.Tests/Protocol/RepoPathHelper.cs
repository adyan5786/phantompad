namespace PhantomPad.Core.Tests.Protocol;

internal static class RepoPathHelper
{
    public static string FindRepoRoot()
    {
        DirectoryInfo? dir = new(AppContext.BaseDirectory);
        while (dir is not null)
        {
            string vectorsDir = Path.Combine(dir.FullName, "protocol", "vectors");
            if (Directory.Exists(vectorsDir))
            {
                return dir.FullName;
            }

            dir = dir.Parent;
        }

        throw new DirectoryNotFoundException("Could not locate repository root containing protocol/vectors.");
    }

    public static string GetVectorFilePath(string fileName) =>
        Path.Combine(FindRepoRoot(), "protocol", "vectors", fileName);

    public static string GetScenariosDirectory() =>
        Path.Combine(FindRepoRoot(), "protocol", "scenarios");
}
