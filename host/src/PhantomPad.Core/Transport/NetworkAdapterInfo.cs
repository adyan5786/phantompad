namespace PhantomPad.Core.Transport;

public enum NetworkAdapterType
{
    Other = 0,
    Ethernet = 1,
    Wifi = 2,
    Tether = 3,
    Loopback = 4,
    BluetoothTether = 5,
}

public enum NetworkCategory
{
    Unknown = 0,
    Public = 1,
    Private = 2,
    DomainAuthenticated = 3,
}

public sealed record NetworkAdapterInfo(
    int InterfaceIndex,
    string Id,
    string Name,
    string Description,
    string IPv4Address,
    NetworkAdapterType Type,
    NetworkCategory Category,
    bool IsUp = true,
    string IPv4Mask = "");
