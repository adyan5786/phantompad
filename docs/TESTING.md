# Test Environment Baseline

| Component | Value |
| :--- | :--- |
| **Phone Model** | Samsung Galaxy S21 FE (`SM-G990B2/DS`) |
| **Android Version** | Android 16 |
| **One UI Version** | One UI 8.0 |
| **Windows 11 Build** | `26300` |
| **Wi-Fi Dongle Model** | Realtek RTL8723B Wireless LAN 802.11n USB 2.0 Network Adapter |
| **Dongle 5 GHz Support** | No (2.4 GHz only — `802.11n`, `802.11g`, `802.11b`) |
| **Hotspot Band Setting** | 2.4 GHz |
| **adb OK** | Yes |

## Bluetooth Hardware

- **Adapter Setup:** Integrated in the Realtek RTL8723B Wi-Fi/Bluetooth combo dongle (no separate Bluetooth adapter).

## USB Tether Testing

- **Subnet parity:** USB-tether interfaces (e.g. `192.168.42.0/24` on RNDIS / `rndis0`) are treated the same as hotspot and LAN subnets:
  - **Host (`InterfacePolicy` / `NetworkInfo`):** `NetworkAdapterType.Tether` is allowed by default even when Windows classifies the RNDIS profile as `Public` or `Unknown` (and emits no Public-network warning), matching a `Private` LAN/hotspot adapter.
  - **Phone (`DiscoveryClient` / `NetworkSelector`):** Unicast to last-known host IP and directed broadcast (`192.168.42.255`) bound to the tether interface address (`192.168.42.129`) run identically to Wi-Fi/hotspot subnets.
- **Phone as PC default gateway:** When USB tethering is active and the phone (`192.168.42.129`) is the PC's default gateway (for example alongside a `Public` Wi-Fi adapter), host receive policy still accepts packets on the tether interface and discovery resolves the host on `192.168.42.x` without special-case routing.
- **Automated coverage:** `InterfacePolicyTests`, `NetworkInfoTests`, `DiscoveryClientTests`, and `NetworkSelectorTests`.