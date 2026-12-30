package forge.web;

import com.google.gson.JsonObject;
import forge.web.lab.HomeNetwork;
import forge.web.lab.HomeNetwork.Home;
import forge.web.protocol.BrowserChannel;
import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** Ours. Playing on a tablet at home: who can connect, and moving the game between devices. */
public class HomeNetworkTest extends WebHubTest {
    private static final class Nobody implements WebServer.Endpoint {
        @Override public void connected(final BrowserChannel channel, final String clientId, final boolean local) { }
        @Override public void disconnected(final BrowserChannel channel) { }
        @Override public void onMessage(final BrowserChannel channel, final JsonObject message) { }
    }

    // Fails if a device outside the home network, or one on the internet, counts as being on it
    @Test
    public void onlyTheSameNetworkIsHome() throws Exception {
        final Home home = new Home("Wi-Fi", InetAddress.getByName("192.168.1.20"), 24);
        Assert.assertTrue(home.holds(InetAddress.getByName("192.168.1.77")));
        Assert.assertFalse(home.holds(InetAddress.getByName("192.168.2.77")));
        Assert.assertFalse(home.holds(InetAddress.getByName("203.0.113.7")));
        Assert.assertFalse(home.holds(InetAddress.getByName("::1")));
    }

    // Fails if the home network can connect while the setting is off, or without the token while it is on, or if turning it off leaves a device connected
    @Test
    public void theHomeNetworkIsLetInOnlyWhileTheSettingIsOn() throws Exception {
        if (HomeNetwork.addresses().isEmpty()) {
            throw new SkipException("this computer is not on a private network");
        }
        final String address = HomeNetwork.addresses().get(0).address().getHostAddress();
        try (WebServer server = new WebServer(new Nobody(), "secret", 0)) {
            Assert.assertTrue(server.homeUrls().isEmpty());
            Assert.assertFalse(reachable(address, server.port()), "reachable while off");
            server.homeNetwork(true);
            Assert.assertEquals(server.homeUrls().get(0), "http://" + address + ":" + server.port() + "/?token=secret");
            Assert.assertEquals(status("http://" + address + ":" + server.port() + "/"), 403);
            Assert.assertEquals(status(server.homeUrls().get(0)), 200);
            Assert.assertEquals(status(server.url()), 200);
            try (Socket open = new Socket(address, server.port())) {
                open.setSoTimeout(5000);
                // The server must have accepted it before the door closes
                open.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\nConnection: keep-alive\r\n\r\n".getBytes());
                Assert.assertTrue(open.getInputStream().read() >= 0);
                server.homeNetwork(false);
                final byte[] rest = new byte[4096];
                while (open.getInputStream().read(rest) >= 0) {
                    // Reads the page's refusal until the connection ends. A connection left open fails with a timeout
                }
            }
            Assert.assertFalse(reachable(address, server.port()), "reachable after turning it off");
            Assert.assertEquals(status(server.url()), 200);
        }
    }

    private static boolean reachable(final String address, final int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(address, port), 2000);
            return true;
        } catch (final IOException e) {
            return false;
        }
    }

    private static int status(final String url) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    // Fails if a tablet cannot take over a game being played on the laptop, if the laptop cannot take it back, or if the game restarts or changes seat on the way
    @Test
    public void aGameMovesBetweenDevices() throws Exception {
        final TestBrowser laptop = hostAt("lobby");
        final TestBrowser tablet = connect("tablet");
        Assert.assertFalse(tablet.hello.get("host").getAsBoolean());
        sessions.onMessage(laptop, TestBrowser.action("decks"));
        final JsonObject table = laptop.awaitLobbyWithSeat();
        final String deck = TestDecks.firstLegal(laptop.awaitDecks());
        for (int seat = 0; seat < table.getAsJsonArray("seats").size(); seat++) {
            sessions.onMessage(laptop, message("setSeat", "index", seat, "deck", deck));
        }
        sessions.onMessage(laptop, message("ready", "ready", true));
        laptop.awaitLobby(l -> l.get("canStart").getAsBoolean(), "the table never became ready");
        sessions.onMessage(laptop, message("start", "spectate", false));
        awaitPriority(laptop);
        final Object game = sessions.hostLobby().getHostedMatch().getGame();

        send(tablet, TestBrowser.action("playHere"));
        tablet.awaitMatching("prompt", p -> true, "the tablet was not shown the game");
        Assert.assertTrue(tablet.hello.get("host").getAsBoolean());
        Assert.assertEquals(str(tablet.hello, "screen"), "playing");
        Assert.assertFalse(laptop.hello.get("host").getAsBoolean());
        Assert.assertEquals(str(laptop.hello, "screen"), "menu");
        Assert.assertFalse(laptop.closed);
        awaitPriority(tablet);

        // A locked tablet comes back to the same game
        sessions.disconnected(tablet);
        final TestBrowser woken = connect("tablet");
        Assert.assertTrue(woken.hello.get("host").getAsBoolean());
        Assert.assertEquals(str(woken.hello, "screen"), "playing");

        // The laptop takes the game back while the tablet is locked
        sessions.disconnected(woken);
        send(laptop, TestBrowser.action("playHere"));
        Assert.assertEquals(str(laptop.hello, "screen"), "playing");
        Assert.assertSame(sessions.hostLobby().getHostedMatch().getGame(), game);
        final TestBrowser late = connect("tablet");
        Assert.assertFalse(late.hello.get("host").getAsBoolean());
        send(laptop, message("leave"));
    }
}
