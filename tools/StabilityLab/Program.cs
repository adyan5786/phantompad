using PhantomPad.Tools.StabilityLab;

if (!LabCliParser.TryParseArgs(args, out LabCliOptions options, out string? error))
{
    Console.Error.WriteLine(error);
    return 1;
}

using var cts = new CancellationTokenSource();
Console.CancelKeyPress += (_, e) =>
{
    e.Cancel = true;
    cts.Cancel();
};

var runner = new StabilityLabRunner();
bool allPassed = true;

if (options.RunQuick)
{
    IReadOnlyList<LabRunResult> results = await runner.RunMatrixAsync(cts.Token);
    string table = PerfTableFormatter.FormatTable(results);
    Console.WriteLine(table);

    if (!string.IsNullOrWhiteSpace(options.OutputPath))
        await File.WriteAllTextAsync(options.OutputPath, table, cts.Token);

    allPassed &= results.All(r => r.Passed);
}

if (options.RunSoak)
{
    Console.WriteLine($"Starting soak for {options.SoakDurationSeconds}s...");
    var (soakPassed, counters, reason) = await runner.RunSoakAsync(options.SoakDurationSeconds, cts.Token);
    Console.WriteLine(
        $"Soak {(soakPassed ? "PASS" : $"FAIL ({reason})")}: " +
        $"stuck={counters.StuckButtons} exc={counters.UnhandledExceptions} pad_err={counters.PadSubmitErrors} " +
        $"disc={counters.UnexpectedDisconnects} mem={counters.MemoryGrowthBytes / 1024.0:F0}KB");
    allPassed &= soakPassed;
}

return allPassed ? 0 : 1;
