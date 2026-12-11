using System.Runtime.InteropServices;
using System.Runtime.Versioning;
using PhantomPad.Core.Transport;

namespace PhantomPad.Windows.Network;

[SupportedOSPlatform("windows")]
internal static class NetworkListManagerInterop
{
    private static readonly Guid ClsidNetworkListManager = new("DCB00C01-570F-4A9B-8D69-199FDBA5723B");

    public static Dictionary<Guid, NetworkCategory> GetAdapterCategories()
    {
        var result = new Dictionary<Guid, NetworkCategory>();
        if (!OperatingSystem.IsWindows())
            return result;

        INetworkListManager? manager = null;
        IEnumNetworkConnections? connections = null;
        try
        {
            Type? comType = Type.GetTypeFromCLSID(ClsidNetworkListManager, throwOnError: false);
            if (comType is null)
                return result;

            manager = Activator.CreateInstance(comType) as INetworkListManager;
            if (manager is null)
                return result;

            manager.GetNetworkConnections(out connections);
            if (connections is null)
                return result;

            while (true)
            {
                int hr = connections.Next(1, out INetworkConnection? conn, out uint fetched);
                if (hr != 0 || fetched == 0 || conn is null)
                    break;

                INetwork? network = null;
                try
                {
                    conn.GetAdapterId(out Guid adapterId);
                    conn.GetNetwork(out network);
                    if (adapterId != Guid.Empty && network is not null)
                    {
                        network.GetCategory(out int rawCategory);
                        NetworkCategory mapped = MapCategory(rawCategory);
                        if (!result.TryGetValue(adapterId, out NetworkCategory existing) || mapped > existing)
                            result[adapterId] = mapped;
                    }
                }
                catch
                {
                }
                finally
                {
                    ReleaseCom(network);
                    ReleaseCom(conn);
                }
            }
        }
        catch
        {
        }
        finally
        {
            ReleaseCom(connections);
            ReleaseCom(manager);
        }

        return result;
    }

    private static NetworkCategory MapCategory(int rawCategory) => rawCategory switch
    {
        0 => NetworkCategory.Public,
        1 => NetworkCategory.Private,
        2 => NetworkCategory.DomainAuthenticated,
        _ => NetworkCategory.Unknown,
    };

    private static void ReleaseCom(object? obj)
    {
        if (obj is not null && Marshal.IsComObject(obj))
            Marshal.FinalReleaseComObject(obj);
    }

    [ComImport]
    [Guid("DCB00000-570F-4A9B-8D69-199FDBA5723B")]
    [InterfaceType(ComInterfaceType.InterfaceIsDual)]
    private interface INetworkListManager
    {
        void GetNetworks(int flags, [MarshalAs(UnmanagedType.Interface)] out object ppEnumNetwork);
        void GetNetwork(Guid gdNetworkId, out INetwork ppNetwork);
        void GetNetworkConnections(out IEnumNetworkConnections ppEnum);
    }

    [ComImport]
    [Guid("DCB00006-570F-4A9B-8D69-199FDBA5723B")]
    [InterfaceType(ComInterfaceType.InterfaceIsDual)]
    private interface IEnumNetworkConnections
    {
        [DispId(-4)]
        void GetNewEnum([MarshalAs(UnmanagedType.IUnknown)] out object ppEnumVar);

        [PreserveSig]
        int Next(uint celt, out INetworkConnection? rgelt, out uint pceltFetched);
    }

    [ComImport]
    [Guid("DCB00005-570F-4A9B-8D69-199FDBA5723B")]
    [InterfaceType(ComInterfaceType.InterfaceIsDual)]
    private interface INetworkConnection
    {
        void GetNetwork(out INetwork ppNetwork);
        bool IsConnectedToInternet();
        bool IsConnected();
        void GetConnectivity(out int pConnectivity);
        void GetConnectionId(out Guid pgdConnectionId);
        void GetAdapterId(out Guid pgdAdapterId);
    }

    [ComImport]
    [Guid("DCB00002-570F-4A9B-8D69-199FDBA5723B")]
    [InterfaceType(ComInterfaceType.InterfaceIsDual)]
    private interface INetwork
    {
        void GetName([MarshalAs(UnmanagedType.BStr)] out string pszName);
        void SetName([MarshalAs(UnmanagedType.BStr)] string szNetworkNewName);
        void GetDescription([MarshalAs(UnmanagedType.BStr)] out string pszDescription);
        void SetDescription([MarshalAs(UnmanagedType.BStr)] string szDescription);
        void GetNetworkId(out Guid pgdNetworkId);
        void GetDomainType(out int pDomainType);
        void GetNetworkConnections(out IEnumNetworkConnections ppEnumNetworkConnection);
        void GetTimeCreatedAndConnected(out uint pdwLowDateTimeCreated, out uint pdwHighDateTimeCreated, out uint pdwLowDateTimeConnected, out uint pdwHighDateTimeConnected);
        bool IsConnectedToInternet();
        bool IsConnected();
        void GetConnectivity(out int pConnectivity);
        void GetCategory(out int pCategory);
    }
}
