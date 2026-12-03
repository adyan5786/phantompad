using Xunit;

namespace PhantomPad.Core.Tests.Protocol;

public sealed class ScenarioRunnerTests
{
    public static IEnumerable<object[]> GetScenarioFiles()
    {
        string dir = RepoPathHelper.GetScenariosDirectory();
        foreach (string path in Directory.GetFiles(dir, "*.json").OrderBy(static p => p, StringComparer.OrdinalIgnoreCase))
        {
            yield return [Path.GetFileName(path), path];
        }
    }

    [Fact]
    public void RequiredScenariosExist()
    {
        string dir = RepoPathHelper.GetScenariosDirectory();
        string[] required =
        [
            "in-order.json",
            "loss-20pct.json",
            "heavy-reorder.json",
            "duplicates.json",
            "stall-then-burst.json",
            "tap-single-loss.json",
            "watchdog.json",
        ];

        foreach (string name in required)
            Assert.True(File.Exists(Path.Combine(dir, name)), $"Missing required scenario: {name}");
    }

    [Theory]
    [MemberData(nameof(GetScenarioFiles))]
    public void Scenario_Passes(string fileName, string fullPath)
    {
        _ = fileName;
        ScenarioRunner.RunFile(fullPath);
    }
}
