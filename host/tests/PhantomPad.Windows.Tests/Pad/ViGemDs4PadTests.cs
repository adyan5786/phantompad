using PhantomPad.Core.Pad;
using PhantomPad.Windows.Pad;
using Xunit;

namespace PhantomPad.Windows.Tests.Pad;

public sealed class ViGemDs4PadTests
{
    [Fact]
    public void TryParseDs4OutputReport_LightbarOnly_PreservesPreviousRumble()
    {
        var previous = new PadFeedback(
            LargeMotor: 200,
            SmallMotor: 120,
            LightbarR: 10,
            LightbarG: 20,
            LightbarB: 30,
            HasLightbar: true);

        byte[] report = new byte[64];
        report[0] = 0x05;
        report[1] = 0x02; // lightbar only
        report[4] = 0;
        report[5] = 0;
        report[6] = 0xFF;
        report[7] = 0x80;
        report[8] = 0x40;

        bool parsed = ViGemDs4Pad.TryParseDs4OutputReport(
            report,
            in previous,
            out PadFeedback updated,
            out bool rumbleUpdated,
            out bool lightbarUpdated);

        Assert.True(parsed);
        Assert.False(rumbleUpdated);
        Assert.True(lightbarUpdated);
        Assert.Equal(200, updated.LargeMotor);
        Assert.Equal(120, updated.SmallMotor);
        Assert.Equal(0xFF, updated.LightbarR);
        Assert.Equal(0x80, updated.LightbarG);
        Assert.Equal(0x40, updated.LightbarB);
        Assert.True(updated.HasLightbar);
    }

    [Fact]
    public void TryParseDs4OutputReport_RumbleOnly_PreservesPreviousLightbar()
    {
        var previous = new PadFeedback(
            LargeMotor: 10,
            SmallMotor: 20,
            LightbarR: 12,
            LightbarG: 34,
            LightbarB: 56,
            HasLightbar: true);

        byte[] report = new byte[64];
        report[0] = 0x05;
        report[1] = 0x01; // rumble only
        report[4] = 180;  // small motor
        report[5] = 240;  // large motor
        report[6] = 0;
        report[7] = 0;
        report[8] = 0;

        bool parsed = ViGemDs4Pad.TryParseDs4OutputReport(
            report,
            in previous,
            out PadFeedback updated,
            out bool rumbleUpdated,
            out bool lightbarUpdated);

        Assert.True(parsed);
        Assert.True(rumbleUpdated);
        Assert.False(lightbarUpdated);
        Assert.Equal(240, updated.LargeMotor);
        Assert.Equal(180, updated.SmallMotor);
        Assert.Equal(12, updated.LightbarR);
        Assert.Equal(34, updated.LightbarG);
        Assert.Equal(56, updated.LightbarB);
        Assert.True(updated.HasLightbar);
    }

    [Fact]
    public void TryParseDs4OutputReport_CombinedPacket_UpdatesRumbleAndLightbar()
    {
        var previous = default(PadFeedback);

        byte[] report = new byte[64];
        report[0] = 0x05;
        report[1] = 0x03; // rumble + lightbar
        report[4] = 77;   // small motor
        report[5] = 155;  // large motor
        report[6] = 10;
        report[7] = 200;
        report[8] = 250;

        bool parsed = ViGemDs4Pad.TryParseDs4OutputReport(
            report,
            in previous,
            out PadFeedback updated,
            out bool rumbleUpdated,
            out bool lightbarUpdated);

        Assert.True(parsed);
        Assert.True(rumbleUpdated);
        Assert.True(lightbarUpdated);
        Assert.Equal(155, updated.LargeMotor);
        Assert.Equal(77, updated.SmallMotor);
        Assert.Equal(10, updated.LightbarR);
        Assert.Equal(200, updated.LightbarG);
        Assert.Equal(250, updated.LightbarB);
        Assert.True(updated.HasLightbar);
    }

    [Fact]
    public void TryParseDs4OutputReport_ShortPacket_ReturnsFalseAndPreservesPrevious()
    {
        var previous = new PadFeedback(50, 60, 10, 20, 30, HasLightbar: true);
        byte[] shortReport = [0x05, 0x03, 0x00, 0x00, 1, 2, 3, 4]; // 8 bytes (< 9)

        bool parsed = ViGemDs4Pad.TryParseDs4OutputReport(
            shortReport,
            in previous,
            out PadFeedback updated,
            out bool rumbleUpdated,
            out bool lightbarUpdated);

        Assert.False(parsed);
        Assert.False(rumbleUpdated);
        Assert.False(lightbarUpdated);
        Assert.Equal(previous, updated);
    }

    [Fact]
    public void TryParseDs4OutputReport_WrongReportId_ReturnsFalseAndPreservesPrevious()
    {
        var previous = new PadFeedback(50, 60, 10, 20, 30, HasLightbar: true);
        byte[] report = new byte[64];
        report[0] = 0x02;
        report[1] = 0x03;

        bool parsed = ViGemDs4Pad.TryParseDs4OutputReport(
            report,
            in previous,
            out PadFeedback updated,
            out bool rumbleUpdated,
            out bool lightbarUpdated);

        Assert.False(parsed);
        Assert.False(rumbleUpdated);
        Assert.False(lightbarUpdated);
        Assert.Equal(previous, updated);
    }

    [Fact]
    public void TryParseDs4OutputReport_NoFlagsSet_ReturnsTrueAndPreservesPrevious()
    {
        var previous = new PadFeedback(50, 60, 10, 20, 30, HasLightbar: true);
        byte[] report = new byte[64];
        report[0] = 0x05;
        report[1] = 0x04; // flash only, neither rumble nor lightbar

        bool parsed = ViGemDs4Pad.TryParseDs4OutputReport(
            report,
            in previous,
            out PadFeedback updated,
            out bool rumbleUpdated,
            out bool lightbarUpdated);

        Assert.True(parsed);
        Assert.False(rumbleUpdated);
        Assert.False(lightbarUpdated);
        Assert.Equal(previous, updated);
    }
}
