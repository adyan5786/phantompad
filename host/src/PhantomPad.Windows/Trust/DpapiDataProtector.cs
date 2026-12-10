using System.Runtime.InteropServices;
using System.Text;

namespace PhantomPad.Windows.Trust;

public interface IDataProtector
{
    byte[] Protect(ReadOnlySpan<byte> plaintext);

    bool TryUnprotect(ReadOnlySpan<byte> protectedBytes, out byte[] plaintext);
}

public sealed class DpapiDataProtector : IDataProtector
{
    private const uint CryptProtectUiForbidden = 0x01;
    private static readonly byte[] Entropy = Encoding.UTF8.GetBytes("PhantomPad.TrustedStore.v1");

    public static DpapiDataProtector Instance { get; } = new();

    public byte[] Protect(ReadOnlySpan<byte> plaintext)
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("DPAPI is only supported on Windows.");

        DATA_BLOB inputBlob = default;
        DATA_BLOB entropyBlob = default;
        DATA_BLOB outputBlob = default;

        try
        {
            inputBlob = AllocBlob(plaintext);
            entropyBlob = AllocBlob(Entropy);

            if (!CryptProtectData(
                    ref inputBlob,
                    szDataDescr: null,
                    ref entropyBlob,
                    pvReserved: nint.Zero,
                    pPromptStruct: nint.Zero,
                    dwFlags: CryptProtectUiForbidden,
                    pDataOut: out outputBlob))
            {
                int err = Marshal.GetLastWin32Error();
                throw new InvalidOperationException($"CryptProtectData failed with Win32 error {err}.");
            }

            if (outputBlob.cbData <= 0 || outputBlob.pbData == nint.Zero)
                return [];

            byte[] result = new byte[outputBlob.cbData];
            Marshal.Copy(outputBlob.pbData, result, 0, outputBlob.cbData);
            return result;
        }
        finally
        {
            FreeInputBlob(ref inputBlob, zeroMemory: true);
            FreeInputBlob(ref entropyBlob, zeroMemory: false);
            if (outputBlob.pbData != nint.Zero)
                LocalFree(outputBlob.pbData);
        }
    }

    public bool TryUnprotect(ReadOnlySpan<byte> protectedBytes, out byte[] plaintext)
    {
        plaintext = [];
        if (!OperatingSystem.IsWindows() || protectedBytes.IsEmpty)
            return false;

        DATA_BLOB inputBlob = default;
        DATA_BLOB entropyBlob = default;
        DATA_BLOB outputBlob = default;

        try
        {
            inputBlob = AllocBlob(protectedBytes);
            entropyBlob = AllocBlob(Entropy);

            if (!CryptUnprotectData(
                    ref inputBlob,
                    ppszDataDescr: nint.Zero,
                    ref entropyBlob,
                    pvReserved: nint.Zero,
                    pPromptStruct: nint.Zero,
                    dwFlags: CryptProtectUiForbidden,
                    pDataOut: out outputBlob))
            {
                return false;
            }

            if (outputBlob.cbData <= 0 || outputBlob.pbData == nint.Zero)
                return true;

            plaintext = new byte[outputBlob.cbData];
            Marshal.Copy(outputBlob.pbData, plaintext, 0, outputBlob.cbData);
            return true;
        }
        finally
        {
            FreeInputBlob(ref inputBlob, zeroMemory: false);
            FreeInputBlob(ref entropyBlob, zeroMemory: false);
            if (outputBlob.pbData != nint.Zero)
            {
                RtlZeroMemory(outputBlob.pbData, (nuint)outputBlob.cbData);
                LocalFree(outputBlob.pbData);
            }
        }
    }

    private static DATA_BLOB AllocBlob(ReadOnlySpan<byte> data)
    {
        if (data.IsEmpty)
            return new DATA_BLOB { cbData = 0, pbData = nint.Zero };

        nint ptr = Marshal.AllocHGlobal(data.Length);
        Marshal.Copy(data.ToArray(), 0, ptr, data.Length);
        return new DATA_BLOB { cbData = data.Length, pbData = ptr };
    }

    private static void FreeInputBlob(ref DATA_BLOB blob, bool zeroMemory)
    {
        if (blob.pbData == nint.Zero)
            return;

        if (zeroMemory && blob.cbData > 0)
            RtlZeroMemory(blob.pbData, (nuint)blob.cbData);

        Marshal.FreeHGlobal(blob.pbData);
        blob.pbData = nint.Zero;
        blob.cbData = 0;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct DATA_BLOB
    {
        public int cbData;
        public nint pbData;
    }

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CryptProtectData(
        ref DATA_BLOB pDataIn,
        string? szDataDescr,
        ref DATA_BLOB pOptionalEntropy,
        nint pvReserved,
        nint pPromptStruct,
        uint dwFlags,
        out DATA_BLOB pDataOut);

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CryptUnprotectData(
        ref DATA_BLOB pDataIn,
        nint ppszDataDescr,
        ref DATA_BLOB pOptionalEntropy,
        nint pvReserved,
        nint pPromptStruct,
        uint dwFlags,
        out DATA_BLOB pDataOut);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern nint LocalFree(nint hMem);

    [DllImport("kernel32.dll")]
    private static extern void RtlZeroMemory(nint dest, nuint length);
}
