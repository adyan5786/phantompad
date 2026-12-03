using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Exceptions;
using Xunit;
using Xunit.Abstractions;
using Xunit.Sdk;

namespace PhantomPad.Windows.Tests.Pad;

[XunitTestCaseDiscoverer(
    "PhantomPad.Windows.Tests.Pad.DeviceFactDiscoverer",
    "PhantomPad.Windows.Tests")]
public sealed class DeviceFactAttribute : FactAttribute;

public sealed class DeviceFactDiscoverer(IMessageSink diagnosticMessageSink)
    : FactDiscoverer(diagnosticMessageSink)
{
    protected override IXunitTestCase CreateTestCase(
        ITestFrameworkDiscoveryOptions discoveryOptions,
        ITestMethod testMethod,
        IAttributeInfo factAttribute) =>
        new DeviceTestCase(
            DiagnosticMessageSink,
            discoveryOptions.MethodDisplayOrDefault(),
            discoveryOptions.MethodDisplayOptionsOrDefault(),
            testMethod);
}

internal sealed class DeviceTestCase : XunitTestCase
{
    [Obsolete("Called by the de-serializer", true)]
    public DeviceTestCase()
    {
    }

    public DeviceTestCase(
        IMessageSink diagnosticMessageSink,
        TestMethodDisplay defaultMethodDisplay,
        TestMethodDisplayOptions defaultMethodDisplayOptions,
        ITestMethod testMethod,
        object[]? testMethodArguments = null)
        : base(
            diagnosticMessageSink,
            defaultMethodDisplay,
            defaultMethodDisplayOptions,
            testMethod,
            testMethodArguments)
    {
    }

    public override Task<RunSummary> RunAsync(
        IMessageSink diagnosticMessageSink,
        IMessageBus messageBus,
        object[] constructorArguments,
        ExceptionAggregator aggregator,
        CancellationTokenSource cancellationTokenSource)
    {
        if (!ViGEmDriverProbe.IsAvailable)
            SkipReason = "ViGEmBus driver is missing.";

        return base.RunAsync(
            diagnosticMessageSink,
            messageBus,
            constructorArguments,
            aggregator,
            cancellationTokenSource);
    }
}

internal static class ViGEmDriverProbe
{
    private static readonly Lazy<bool> s_isAvailable = new(CheckAvailable);

    public static bool IsAvailable => s_isAvailable.Value;

    private static bool CheckAvailable()
    {
        try
        {
            using var client = new ViGEmClient();
            return true;
        }
        catch (VigemBusNotFoundException)
        {
            return false;
        }
        catch
        {
            return true;
        }
    }
}
