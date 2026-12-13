package app.plait.shield

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.plait.shield.vpn.Tunnels

/** Sample screens: `am start -n app.plait.shield.screenshot/app.plait.shield.ScreenshotActivity --ei tab 2 --ez off true` */
class ScreenshotActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val tab = intent.getIntExtra("tab", 0)
        val off = intent.getBooleanExtra("off", false)
        val ts = Tunnels.Tailscale(
            wanted = true, running = true, state = Tunnels.TsState.Running, tailnet = "example.ts.net",
            user = "you@example.com", selfName = "pixel-8-pro", selfIp = "100.101.7.12",
            peers = listOf(
                Tunnels.Peer("1", "nas", "100.88.4.2", "linux", true),
                Tunnels.Peer("2", "desktop", "100.90.1.5", "linux", true),
                Tunnels.Peer("3", "laptop", "100.77.3.9", "windows", false),
            ),
        )
        val wg = listOf(
            Tunnels.WgTunnel("home", wanted = !off, up = !off, rx = 18_400_000, tx = 2_100_000,
                handshakeMillis = System.currentTimeMillis() - 42_000, error = null, full = false),
            Tunnels.WgTunnel("lab", wanted = false, up = false, 0, 0, 0, null, full = false),
        )
        val status = Tunnels.Status(tailscale = if (off) Tunnels.Tailscale() else ts, wireguard = wg)
        setContent {
            ShieldTheme {
                ShieldApp(0, ShieldFixture(PrivateDns("hostname", "dns.quad9.net"), 42168, tab, VpnFixture(status)))
            }
        }
    }
}
