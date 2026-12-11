using System.Runtime.InteropServices;
using System.Runtime.Versioning;
using Microsoft.Win32;

namespace PhantomPad.Windows.Network;

[SupportedOSPlatform("windows")]
internal static class WifiNativeProbe
{
    private static readonly Guid GuidWirelessSubgroup = new("19cbb8fa-5279-450e-9fac-8a3d5fedd0c1");
    private static readonly Guid GuidWifiPowerSaving = new("12bbebe6-58d6-4636-95bb-3217ef867c1a");
    private const string NetClassRegistryPath = @"SYSTEM\CurrentControlSet\Control\Class\{4d36e972-e325-11ce-bfc1-08002be10318}";
    private const uint WlanIntfOpcodeChannelNumber = 8;
    private const uint WlanIntfStateConnected = 1;

    public static WifiPowerSaveState ProbePowerSaveState(IReadOnlyCollection<string> wifiAdapterIds)
    {
        if (!OperatingSystem.IsWindows())
            return WifiPowerSaveState.Unknown;

        bool anyPowerSaving = false;
        bool anyKnown = false;

        if (TryReadPowerPlanWifiSetting(out uint planValue))
        {
            anyKnown = true;
            if (planValue != 0)
                anyPowerSaving = true;
        }

        foreach (string adapterId in wifiAdapterIds)
        {
            if (TryReadAdapterPnpPowerSave(adapterId, out bool pnpEnabled))
            {
                anyKnown = true;
                if (pnpEnabled)
                    anyPowerSaving = true;
            }
        }

        if (!anyKnown)
            return WifiPowerSaveState.Unknown;

        return anyPowerSaving ? WifiPowerSaveState.PowerSavingEnabled : WifiPowerSaveState.MaximumPerformance;
    }

    public static WifiBand ProbeConnectedWifiBand()
    {
        if (!OperatingSystem.IsWindows())
            return WifiBand.Unknown;

        IntPtr clientHandle = IntPtr.Zero;
        IntPtr listPtr = IntPtr.Zero;
        try
        {
            if (WlanOpenHandle(2, IntPtr.Zero, out _, out clientHandle) != 0 || clientHandle == IntPtr.Zero)
                return WifiBand.Unknown;

            if (WlanEnumInterfaces(clientHandle, IntPtr.Zero, out listPtr) != 0 || listPtr == IntPtr.Zero)
                return WifiBand.Unknown;

            int count = Marshal.ReadInt32(listPtr, 0);
            IntPtr itemPtr = IntPtr.Add(listPtr, 8);
            int itemSize = Marshal.SizeOf<WlanInterfaceInfo>();

            for (int i = 0; i < count; i++)
            {
                WlanInterfaceInfo info = Marshal.PtrToStructure<WlanInterfaceInfo>(itemPtr);
                itemPtr = IntPtr.Add(itemPtr, itemSize);

                if (info.State != WlanIntfStateConnected)
                    continue;

                if (WlanQueryInterface(clientHandle, ref info.InterfaceGuid, WlanIntfOpcodeChannelNumber, IntPtr.Zero, out uint dataSize, out IntPtr dataPtr, IntPtr.Zero) == 0 &&
                    dataPtr != IntPtr.Zero)
                {
                    try
                    {
                        if (dataSize >= sizeof(int))
                        {
                            int channel = Marshal.ReadInt32(dataPtr);
                            return ClassifyChannel(channel);
                        }
                    }
                    finally
                    {
                        WlanFreeMemory(dataPtr);
                    }
                }
            }
        }
        catch
        {
        }
        finally
        {
            if (listPtr != IntPtr.Zero)
                WlanFreeMemory(listPtr);
            if (clientHandle != IntPtr.Zero)
                WlanCloseHandle(clientHandle, IntPtr.Zero);
        }

        return WifiBand.Unknown;
    }

    internal static WifiBand ClassifyChannel(int channel) => channel switch
    {
        >= 1 and <= 14 => WifiBand.Band24GHz,
        >= 32 and <= 177 => WifiBand.Band5GHz,
        > 177 => WifiBand.Band6GHz,
        _ => WifiBand.Unknown,
    };

    private static bool TryReadPowerPlanWifiSetting(out uint value)
    {
        value = 0;
        IntPtr schemePtr = IntPtr.Zero;
        try
        {
            if (PowerGetActiveScheme(IntPtr.Zero, out schemePtr) != 0 || schemePtr == IntPtr.Zero)
                return false;

            Guid scheme = Marshal.PtrToStructure<Guid>(schemePtr);
            Guid subgroup = GuidWirelessSubgroup;
            Guid setting = GuidWifiPowerSaving;

            bool onAc = !GetSystemPowerStatus(out SystemPowerStatus status) || status.ACLineStatus != 0;
            uint err = onAc
                ? PowerReadACValueIndex(IntPtr.Zero, ref scheme, ref subgroup, ref setting, out value)
                : PowerReadDCValueIndex(IntPtr.Zero, ref scheme, ref subgroup, ref setting, out value);

            return err == 0;
        }
        catch
        {
            return false;
        }
        finally
        {
            if (schemePtr != IntPtr.Zero)
                LocalFree(schemePtr);
        }
    }

    private static bool TryReadAdapterPnpPowerSave(string adapterId, out bool powerSaveEnabled)
    {
        powerSaveEnabled = false;
        if (string.IsNullOrWhiteSpace(adapterId))
            return false;

        try
        {
            using RegistryKey? classKey = Registry.LocalMachine.OpenSubKey(NetClassRegistryPath, writable: false);
            if (classKey is null)
                return false;

            foreach (string subKeyName in classKey.GetSubKeyNames())
            {
                using RegistryKey? subKey = classKey.OpenSubKey(subKeyName, writable: false);
                if (subKey?.GetValue("NetCfgInstanceId") is not string cfgId)
                    continue;

                if (!string.Equals(cfgId, adapterId, StringComparison.OrdinalIgnoreCase))
                    continue;

                if (subKey.GetValue("PnPCapabilities") is int pnp)
                {
                    // Bit 0x10 (16) = "Allow the computer to turn off this device to save power" DISABLED when set.
                    powerSaveEnabled = (pnp & 0x10) == 0;
                    return true;
                }

                return false;
            }
        }
        catch
        {
        }

        return false;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SystemPowerStatus
    {
        public byte ACLineStatus;
        public byte BatteryFlag;
        public byte BatteryLifePercent;
        public byte SystemStatusFlag;
        public int BatteryLifeTime;
        public int BatteryFullLifeTime;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct WlanInterfaceInfo
    {
        public Guid InterfaceGuid;

        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)]
        public string InterfaceDescription;

        public uint State;
    }

    [DllImport("kernel32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetSystemPowerStatus(out SystemPowerStatus lpSystemPowerStatus);

    [DllImport("kernel32.dll")]
    private static extern IntPtr LocalFree(IntPtr hMem);

    [DllImport("powrprof.dll")]
    private static extern uint PowerGetActiveScheme(IntPtr userRootPowerKey, out IntPtr activePolicyGuid);

    [DllImport("powrprof.dll")]
    private static extern uint PowerReadACValueIndex(
        IntPtr rootPowerKey,
        ref Guid schemeGuid,
        ref Guid subGroupOfPowerSettingsGuid,
        ref Guid powerSettingGuid,
        out uint acValueIndex);

    [DllImport("powrprof.dll")]
    private static extern uint PowerReadDCValueIndex(
        IntPtr rootPowerKey,
        ref Guid schemeGuid,
        ref Guid subGroupOfPowerSettingsGuid,
        ref Guid powerSettingGuid,
        out uint dcValueIndex);

    [DllImport("wlanapi.dll")]
    private static extern uint WlanOpenHandle(uint dwClientVersion, IntPtr pReserved, out uint pdwNegotiatedVersion, out IntPtr phClientHandle);

    [DllImport("wlanapi.dll")]
    private static extern uint WlanCloseHandle(IntPtr hClientHandle, IntPtr pReserved);

    [DllImport("wlanapi.dll")]
    private static extern uint WlanEnumInterfaces(IntPtr hClientHandle, IntPtr pReserved, out IntPtr ppInterfaceList);

    [DllImport("wlanapi.dll")]
    private static extern uint WlanQueryInterface(
        IntPtr hClientHandle,
        ref Guid pInterfaceGuid,
        uint opCode,
        IntPtr pReserved,
        out uint pdwDataSize,
        out IntPtr ppData,
        IntPtr pWlanOpcodeValueType);

    [DllImport("wlanapi.dll")]
    private static extern void WlanFreeMemory(IntPtr pMemory);
}
