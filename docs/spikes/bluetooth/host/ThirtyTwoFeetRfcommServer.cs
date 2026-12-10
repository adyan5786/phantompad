using System.Net.Sockets;
using InTheHand.Net.Bluetooth;
using InTheHand.Net.Sockets;

namespace BtSpikeHost;

internal static class ThirtyTwoFeetRfcommServer
{
    public static void Run(Guid serviceUuid, bool requireAuth, bool requireEncrypt, bool singleSession, Action<Stream, string> handleClient)
    {
        var listener = new BluetoothListener(serviceUuid)
        {
            ServiceName = "PhantomPadBtSpike"
        };

        listener.Start();
        Console.WriteLine($"[32feet] Listening on UUID={serviceUuid} (note: BluetoothListener 4.2.2 exposes no pre-accept Authenticate/Encrypt; requested auth={requireAuth})");

        try
        {
            while (true)
            {
                using BluetoothClient client = listener.AcceptBluetoothClient();
                string peer = $"{client.RemoteMachineName} ({client.Client?.RemoteEndPoint})";
                Console.WriteLine($"[32feet] Accepted {peer} Authenticate={client.Authenticate} Encrypt={client.Encrypt}");
                using NetworkStream stream = client.GetStream();
                handleClient(stream, peer);
                if (singleSession)
                {
                    break;
                }
            }
        }
        finally
        {
            listener.Stop();
        }
    }
}
