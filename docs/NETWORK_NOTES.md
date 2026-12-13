# Network notes

## Mobile hotspot with Mobile Data off
When Mobile Data is off, Windows marks the hotspot as "No Internet" and its WLAN AutoConfig service periodically scans other channels. On single-antenna Wi-Fi dongles this likely knocks the connection offline. Keep Mobile Data on during hotspot sessions, or use USB tethering.

## Heavy downloads on a 2.4 GHz hotspot
Controller UDP sockets mark DSCP EF (`0xB8`) by default to prioritize input frames over background Wi-Fi traffic on 2.4 GHz hotspots. However, heavily saturating the link (for example a large download on the PC) can still raise controller delay (measured p99 ~94–149 ms vs 143–405 ms unmarked). Use USB tethering when downloading while playing.

## Bluetooth tethering (slow-paced games only)
Bluetooth PAN tethering works with PhantomPad without any extra setup: turn on Bluetooth tethering on the phone, connect the PC through Windows (Devices and Printers, right-click the phone, Connect using, Access point), switch PC Wi-Fi off, and connect as usual. Measured median round trip is about 30 ms, but delay spikes of 100 to 350 ms occur, so it is not recommended for action games. Use USB tethering or the hotspot instead.