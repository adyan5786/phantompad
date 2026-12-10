using System.Text;
using System.Text.Unicode;
using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.Session;

public enum PairingOp : byte
{
    HelloName = 1,
    Confirm = 2,
    Commit = 3,
}

public static class PairingCodec
{
    public const uint PairingLayoutHash = 0x50414952u; // "PAIR"
    public const int MaxEncodedBytes = 2 + ProtocolConstants.MaxHostNameBytes;

    public static bool TryEncodeHelloName(string name, Span<byte> destination, out int bytesWritten)
    {
        bytesWritten = 0;
        if (destination.Length < 2)
            return false;

        string safeName = name ?? string.Empty;
        int utf8Len = TruncateUtf8Length(safeName, ProtocolConstants.MaxHostNameBytes);
        if (destination.Length < 2 + utf8Len)
            return false;

        destination[0] = (byte)PairingOp.HelloName;
        destination[1] = (byte)utf8Len;
        if (utf8Len > 0)
            Encoding.UTF8.GetBytes(safeName.AsSpan(0, CountCharsForUtf8Bytes(safeName, utf8Len)), destination.Slice(2, utf8Len));

        bytesWritten = 2 + utf8Len;
        return true;
    }

    public static bool TryEncodeOp(PairingOp op, Span<byte> destination, out int bytesWritten)
    {
        if (op is not (PairingOp.Confirm or PairingOp.Commit) || destination.Length < 1)
        {
            bytesWritten = 0;
            return false;
        }

        destination[0] = (byte)op;
        bytesWritten = 1;
        return true;
    }

    public static bool TryDecode(in LayoutPayload layout, out PairingOp op, out string name)
    {
        op = default;
        name = string.Empty;

        if (layout.LayoutHash != PairingLayoutHash ||
            layout.ChunkIndex != 0 ||
            layout.TotalChunks != 1)
        {
            return false;
        }

        ReadOnlySpan<byte> data = layout.ChunkData.Span;
        if (data.Length < 1)
            return false;

        op = (PairingOp)data[0];
        switch (op)
        {
            case PairingOp.HelloName:
            {
                if (data.Length < 2)
                    return false;

                int nameLen = data[1];
                if (nameLen > ProtocolConstants.MaxHostNameBytes || data.Length != 2 + nameLen)
                    return false;

                ReadOnlySpan<byte> nameBytes = data.Slice(2, nameLen);
                if (!Utf8.IsValid(nameBytes))
                    return false;

                name = nameLen == 0 ? string.Empty : Encoding.UTF8.GetString(nameBytes);
                return true;
            }

            case PairingOp.Confirm:
            case PairingOp.Commit:
                return data.Length == 1;

            default:
                op = default;
                return false;
        }
    }

    private static int TruncateUtf8Length(string value, int maxBytes)
    {
        int total = 0;
        int i = 0;
        while (i < value.Length)
        {
            int charCount = char.IsHighSurrogate(value[i]) && i + 1 < value.Length && char.IsLowSurrogate(value[i + 1]) ? 2 : 1;
            int byteCount = Encoding.UTF8.GetByteCount(value.AsSpan(i, charCount));
            if (total + byteCount > maxBytes)
                break;

            total += byteCount;
            i += charCount;
        }

        return total;
    }

    private static int CountCharsForUtf8Bytes(string value, int targetBytes)
    {
        int total = 0;
        int i = 0;
        while (i < value.Length && total < targetBytes)
        {
            int charCount = char.IsHighSurrogate(value[i]) && i + 1 < value.Length && char.IsLowSurrogate(value[i + 1]) ? 2 : 1;
            total += Encoding.UTF8.GetByteCount(value.AsSpan(i, charCount));
            i += charCount;
        }

        return i;
    }
}
