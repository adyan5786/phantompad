using PhantomPad.Core.Pad;
using PhantomPad.Windows.Pad;

using var pad = new ViGemPad();
pad.Rumble += (large, small) => Console.WriteLine($"Rumble: large={large}, small={small}");

var plugResult = pad.Plug();
if (!plugResult.IsSuccess)
{
    Console.WriteLine($"Plug failed: {plugResult.Error}");
    return plugResult.Error == PadError.DriverMissing ? 0 : 1;
}

Console.WriteLine("Plugged virtual Xbox 360 pad. Holding A for 2 s...");
pad.Submit(PadState.Neutral with { Buttons = PadButtons.A });
Thread.Sleep(2000);

Console.WriteLine("Sweeping left stick for 3 s...");
const int steps = 60;
for (int i = 0; i < steps; i++)
{
    double angle = 2.0 * Math.PI * i / steps;
    short x = (short)(Math.Cos(angle) * short.MaxValue);
    short y = (short)(Math.Sin(angle) * short.MaxValue);
    pad.Submit(PadState.Neutral with { LeftX = x, LeftY = y });
    Thread.Sleep(50);
}

pad.Submit(PadState.Neutral);
pad.Unplug();
Console.WriteLine("Unplugged.");
return 0;
