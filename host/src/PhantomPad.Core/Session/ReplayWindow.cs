namespace PhantomPad.Core.Session;

/// <summary>
/// 64-entry anti-replay sliding window over strictly positive 64-bit frame counters.
/// </summary>
public struct ReplayWindow
{
    public const int Size = 64;

    private ulong _highestCounter;
    private ulong _bitmap;

    public ulong HighestCounter => _highestCounter;

    public readonly bool CanAccept(ulong counter)
    {
        if (counter == 0 || counter == ulong.MaxValue)
        {
            return false;
        }

        if (_highestCounter == 0 || counter > _highestCounter)
        {
            return true;
        }

        ulong diff = _highestCounter - counter;
        if (diff >= Size)
        {
            return false;
        }

        return (_bitmap & (1UL << (int)diff)) == 0;
    }

    public void MarkAccepted(ulong counter)
    {
        if (counter == 0 || counter == ulong.MaxValue)
        {
            return;
        }

        if (counter > _highestCounter)
        {
            ulong shift = counter - _highestCounter;
            _bitmap = shift >= Size ? 1UL : ((_bitmap << (int)shift) | 1UL);
            _highestCounter = counter;
            return;
        }

        ulong diff = _highestCounter - counter;
        if (diff < Size)
        {
            _bitmap |= 1UL << (int)diff;
        }
    }
}
