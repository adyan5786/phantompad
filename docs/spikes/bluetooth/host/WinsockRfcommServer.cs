using System.ComponentModel;
using System.Runtime.InteropServices;

namespace BtSpikeHost;

internal static class WinsockRfcommServer
{
    private const int AF_BTH = 32;
    private const int SOCK_STREAM = 1;
    private const int BTHPROTO_RFCOMM = 3;
    private const int SOL_RFCOMM = 3;
    private const uint BT_PORT_ANY = 0xFFFFFFFF;
    private const int NS_BTH = 16;
    private const int RNRSERVICE_REGISTER = 0;
    private const int RNRSERVICE_DELETE = 2;
    private const uint SO_BTH_AUTHENTICATE = 0x80000001;
    private const uint SO_BTH_ENCRYPT = 0x00000002;
    private static readonly IntPtr INVALID_SOCKET = new(-1);

    [StructLayout(LayoutKind.Sequential, Pack = 1)]
    private struct SOCKADDR_BTH
    {
        public ushort addressFamily;
        public ulong btAddr;
        public Guid serviceClassId;
        public uint port;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SOCKET_ADDRESS
    {
        public IntPtr lpSockaddr;
        public int iSockaddrLength;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct CSADDR_INFO
    {
        public SOCKET_ADDRESS LocalAddr;
        public SOCKET_ADDRESS RemoteAddr;
        public int iSocketType;
        public int iProtocol;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct WSAQUERYSET
    {
        public int dwSize;
        public string? lpszServiceInstanceName;
        public IntPtr lpServiceClassId;
        public IntPtr lpVersion;
        public string? lpszComment;
        public uint dwNameSpace;
        public IntPtr lpNSProviderId;
        public string? lpszContext;
        public uint dwNumberOfProtocols;
        public IntPtr lpafpProtocols;
        public string? lpszQueryString;
        public uint dwNumberOfCsAddrs;
        public IntPtr lpcsaBuffer;
        public uint dwOutputFlags;
        public IntPtr lpBlob;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct WSAData
    {
        public ushort wVersion;
        public ushort wHighVersion;
        [MarshalAs(UnmanagedType.ByValArray, SizeConst = 257)]
        public byte[] szDescription;
        [MarshalAs(UnmanagedType.ByValArray, SizeConst = 129)]
        public byte[] szSystemStatus;
        public ushort iMaxSockets;
        public ushort iMaxUdpDg;
        public IntPtr lpVendorInfo;
    }

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int WSAStartup(ushort wVersionRequested, out WSAData lpWSAData);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int WSACleanup();

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern IntPtr socket(int af, int type, int protocol);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int closesocket(IntPtr s);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int setsockopt(IntPtr s, int level, uint optname, ref uint optval, int optlen);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int bind(IntPtr s, ref SOCKADDR_BTH name, int namelen);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int getsockname(IntPtr s, ref SOCKADDR_BTH name, ref int namelen);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int listen(IntPtr s, int backlog);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern IntPtr accept(IntPtr s, ref SOCKADDR_BTH addr, ref int addrlen);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int recv(IntPtr s, byte[] buf, int len, int flags);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int send(IntPtr s, byte[] buf, int len, int flags);

    [DllImport("ws2_32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern int WSASetService(ref WSAQUERYSET lpqsRegInfo, int essOperation, uint dwControlFlags);

    [DllImport("ws2_32.dll")]
    private static extern int WSAGetLastError();

    public static void Run(Guid serviceUuid, bool requireAuth, bool requireEncrypt, bool singleSession, Action<Stream, string> handleClient)
    {
        int wsaErr = WSAStartup(0x0202, out _);
        if (wsaErr != 0)
        {
            throw new Win32Exception(wsaErr, $"WSAStartup failed: {wsaErr}");
        }

        IntPtr listenSock = INVALID_SOCKET;
        IntPtr ptrSockAddr = IntPtr.Zero;
        IntPtr ptrCsAddr = IntPtr.Zero;
        IntPtr ptrGuid = IntPtr.Zero;
        bool sdpRegistered = false;
        WSAQUERYSET wqs = default;

        try
        {
            listenSock = socket(AF_BTH, SOCK_STREAM, BTHPROTO_RFCOMM);
            if (listenSock == INVALID_SOCKET)
            {
                ThrowWsa("socket(AF_BTH)");
            }

            if (requireAuth)
            {
                uint val = 1;
                if (setsockopt(listenSock, SOL_RFCOMM, SO_BTH_AUTHENTICATE, ref val, sizeof(uint)) != 0)
                {
                    ThrowWsa("setsockopt(SO_BTH_AUTHENTICATE)");
                }
            }

            if (requireEncrypt)
            {
                uint val = 1;
                if (setsockopt(listenSock, SOL_RFCOMM, SO_BTH_ENCRYPT, ref val, sizeof(uint)) != 0)
                {
                    ThrowWsa("setsockopt(SO_BTH_ENCRYPT)");
                }
            }

            var localAddr = new SOCKADDR_BTH
            {
                addressFamily = AF_BTH,
                btAddr = 0,
                serviceClassId = Guid.Empty,
                port = BT_PORT_ANY
            };

            int addrSize = Marshal.SizeOf<SOCKADDR_BTH>();
            if (bind(listenSock, ref localAddr, addrSize) != 0)
            {
                ThrowWsa("bind(AF_BTH)");
            }

            var boundAddr = new SOCKADDR_BTH();
            int boundLen = addrSize;
            if (getsockname(listenSock, ref boundAddr, ref boundLen) != 0)
            {
                ThrowWsa("getsockname");
            }

            if (listen(listenSock, 4) != 0)
            {
                ThrowWsa("listen");
            }

            var sdpAddr = new SOCKADDR_BTH
            {
                addressFamily = AF_BTH,
                btAddr = boundAddr.btAddr,
                serviceClassId = serviceUuid,
                port = boundAddr.port
            };

            ptrSockAddr = Marshal.AllocHGlobal(addrSize);
            Marshal.StructureToPtr(sdpAddr, ptrSockAddr, false);

            var csAddr = new CSADDR_INFO
            {
                LocalAddr = new SOCKET_ADDRESS { lpSockaddr = ptrSockAddr, iSockaddrLength = addrSize },
                RemoteAddr = new SOCKET_ADDRESS { lpSockaddr = IntPtr.Zero, iSockaddrLength = 0 },
                iSocketType = SOCK_STREAM,
                iProtocol = BTHPROTO_RFCOMM
            };

            ptrCsAddr = Marshal.AllocHGlobal(Marshal.SizeOf<CSADDR_INFO>());
            Marshal.StructureToPtr(csAddr, ptrCsAddr, false);

            ptrGuid = Marshal.AllocHGlobal(Marshal.SizeOf<Guid>());
            Marshal.StructureToPtr(serviceUuid, ptrGuid, false);

            wqs = new WSAQUERYSET
            {
                dwSize = Marshal.SizeOf<WSAQUERYSET>(),
                lpszServiceInstanceName = "PhantomPadBtSpike",
                lpServiceClassId = ptrGuid,
                lpszComment = "PhantomPad RFCOMM Spike",
                dwNameSpace = NS_BTH,
                dwNumberOfCsAddrs = 1,
                lpcsaBuffer = ptrCsAddr
            };

            if (WSASetService(ref wqs, RNRSERVICE_REGISTER, 0) != 0)
            {
                ThrowWsa("WSASetService(REGISTER)");
            }
            sdpRegistered = true;

            Console.WriteLine($"[winsock] Listening on channel={boundAddr.port} UUID={serviceUuid} Authenticate={requireAuth} Encrypt={requireEncrypt}");

            while (true)
            {
                var remoteAddr = new SOCKADDR_BTH();
                int remoteLen = addrSize;
                IntPtr clientSock = accept(listenSock, ref remoteAddr, ref remoteLen);
                if (clientSock == INVALID_SOCKET)
                {
                    ThrowWsa("accept");
                }

                string peer = FormatBtAddr(remoteAddr.btAddr);
                Console.WriteLine($"[winsock] Accepted {peer} port={remoteAddr.port}");
                try
                {
                    using var stream = new WinsockStream(clientSock);
                    handleClient(stream, peer);
                }
                finally
                {
                    closesocket(clientSock);
                }

                if (singleSession)
                {
                    break;
                }
            }
        }
        finally
        {
            if (sdpRegistered)
            {
                WSASetService(ref wqs, RNRSERVICE_DELETE, 0);
            }
            if (listenSock != INVALID_SOCKET)
            {
                closesocket(listenSock);
            }
            if (ptrSockAddr != IntPtr.Zero) Marshal.FreeHGlobal(ptrSockAddr);
            if (ptrCsAddr != IntPtr.Zero) Marshal.FreeHGlobal(ptrCsAddr);
            if (ptrGuid != IntPtr.Zero) Marshal.FreeHGlobal(ptrGuid);
            WSACleanup();
        }
    }

    private static string FormatBtAddr(ulong btAddr)
    {
        return $"{(btAddr >> 40) & 0xFF:X2}:{(btAddr >> 32) & 0xFF:X2}:{(btAddr >> 24) & 0xFF:X2}:{(btAddr >> 16) & 0xFF:X2}:{(btAddr >> 8) & 0xFF:X2}:{btAddr & 0xFF:X2}";
    }

    private static void ThrowWsa(string op)
    {
        int err = WSAGetLastError();
        throw new Win32Exception(err, $"{op} failed with WSA error {err}");
    }

    private sealed class WinsockStream(IntPtr sock) : Stream
    {
        private readonly byte[] _scratchRead = new byte[4096];
        private readonly byte[] _scratchWrite = new byte[4096];

        public override bool CanRead => true;
        public override bool CanSeek => false;
        public override bool CanWrite => true;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
        public override void Flush() { }
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();

        public override int Read(byte[] buffer, int offset, int count)
        {
            int toRead = Math.Min(count, _scratchRead.Length);
            int n = recv(sock, _scratchRead, toRead, 0);
            if (n < 0)
            {
                ThrowWsa("recv");
            }
            if (n > 0)
            {
                Buffer.BlockCopy(_scratchRead, 0, buffer, offset, n);
            }
            return n;
        }

        public override void Write(byte[] buffer, int offset, int count)
        {
            int sent = 0;
            while (sent < count)
            {
                int chunk = Math.Min(count - sent, _scratchWrite.Length);
                Buffer.BlockCopy(buffer, offset + sent, _scratchWrite, 0, chunk);
                int n = send(sock, _scratchWrite, chunk, 0);
                if (n <= 0)
                {
                    ThrowWsa("send");
                }
                sent += n;
            }
        }
    }
}
