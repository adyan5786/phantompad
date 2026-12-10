using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.Session;

public interface ISession : IDisposable
{
    uint SessionId { get; }
    bool IsEstablished { get; }
    bool Encrypt(ReadOnlySpan<byte> plaintextFrame, Span<byte> encryptedFrame, out int bytesWritten, out ProtocolErrorCode error);
    bool TryDecrypt(ReadOnlySpan<byte> encryptedFrame, Span<byte> plaintextFrame, out int bytesWritten, out ProtocolErrorCode error);
}
