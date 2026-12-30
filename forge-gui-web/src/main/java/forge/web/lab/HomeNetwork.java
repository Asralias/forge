package forge.web.lab;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Ours, not Forge's. This computer's addresses on a home network, and whether another device is on the same one. */
public final class HomeNetwork {
    /** Networks that reach beyond the home, by a word in the adapter's name. */
    private static final List<String> FAR = List.of("vpn", "tap-", "wireguard", "wintun", "tailscale", "zerotier", "hamachi", "tunnel");
    /** Networks inside this computer, such as a virtual machine's. They are listed last. */
    private static final List<String> INSIDE = List.of("virtual", "vmware", "hyper-v", "vethernet", "docker", "wsl");
    /** The size of almost every home network, used when Windows does not say. */
    private static final int USUAL_PREFIX = 24;

    /** One of this computer's addresses. prefix is how many of its first bits name the network. */
    public record Home(String adapter, InetAddress address, int prefix) {
        /** Whether a device at that address is on this same network. Anything on the internet is not. */
        public boolean holds(final InetAddress other) {
            if (!(other instanceof Inet4Address) || !privateAddress(other)) {
                return false;
            }
            final int shift = 32 - prefix;
            return bits(address) >>> shift == bits(other) >>> shift;
        }
    }

    private HomeNetwork() {
    }

    /** The addresses another device at home could use, the likeliest first. */
    public static List<Home> addresses() throws IOException {
        final List<Home> found = new ArrayList<>();
        for (final NetworkInterface adapter : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!adapter.isUp() || adapter.isLoopback() || adapter.isPointToPoint() || named(adapter, FAR)) {
                continue;
            }
            for (final InterfaceAddress a : adapter.getInterfaceAddresses()) {
                if (a.getAddress() instanceof Inet4Address && privateAddress(a.getAddress())) {
                    final int prefix = a.getNetworkPrefixLength();
                    found.add(new Home(adapter.getDisplayName(), a.getAddress(), prefix < 8 || prefix > 30 ? USUAL_PREFIX : prefix));
                }
            }
        }
        final InetAddress routed = routed();
        found.sort(Comparator.comparing((Home h) -> !h.address().equals(routed)).thenComparing(h -> named(h.adapter(), INSIDE)));
        return found;
    }

    /** The ranges that routers give out at home. No address on the internet is in them. */
    static boolean privateAddress(final InetAddress address) {
        return address.isSiteLocalAddress();
    }

    /** The address this computer uses to reach its router, or null. Connecting this kind of socket sends nothing. */
    private static InetAddress routed() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{8, 8, 8, 8}), 53));
            return socket.getLocalAddress();
        } catch (final IOException | RuntimeException e) {
            return null;
        }
    }

    private static boolean named(final NetworkInterface adapter, final List<String> words) {
        return named(adapter.getName(), words) || named(adapter.getDisplayName(), words);
    }

    private static boolean named(final String name, final List<String> words) {
        return name != null && words.stream().anyMatch(name.toLowerCase(Locale.ROOT)::contains);
    }

    private static int bits(final InetAddress address) {
        int out = 0;
        for (final byte b : address.getAddress()) {
            out = out << 8 | b & 0xff;
        }
        return out;
    }
}
