package forge.web.lab;

import forge.util.IHasForgeLog;
import forge.web.lab.HomeNetwork.Home;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.util.concurrent.DefaultThreadFactory;
import io.netty.util.concurrent.GlobalEventExecutor;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Ours, not Forge's. Lets devices on the home network reach the web server while the setting is on. It listens on this computer's home
 * addresses only, beside the server's own address for this computer, so turning it on or off never disturbs a game being played here.
 */
public final class HomeDoor implements AutoCloseable, IHasForgeLog {
    /** The address changes when the laptop joins another network, or when the router gives it a new one. */
    private static final int LOOK_AGAIN_SECONDS = 10;
    private final ServerBootstrap server;
    private final ChannelHandler page;
    private final int port;
    private final Map<Home, Channel> doors = new LinkedHashMap<>();
    /** Once closed it stays closed, so a device let in at the last moment is disconnected too. */
    private final ChannelGroup visitors = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE, true);
    private final ScheduledExecutorService watch = Executors.newSingleThreadScheduledExecutor(new DefaultThreadFactory("HomeDoor", true));
    private volatile List<Home> open = List.of();
    private boolean closed;

    /** page handles a connection as the server handles one from this computer. */
    public HomeDoor(final ServerBootstrap server, final ChannelHandler page, final int port) {
        this.server = server;
        this.page = page;
        this.port = port;
        look();
        watch.scheduleWithFixedDelay(this::look, LOOK_AGAIN_SECONDS, LOOK_AGAIN_SECONDS, TimeUnit.SECONDS);
    }

    /** The addresses that are being listened on, the likeliest first. Empty when there is no home network. */
    public List<Home> open() {
        return open;
    }

    private synchronized void look() {
        if (closed) {
            return;
        }
        final List<Home> now;
        try {
            now = HomeNetwork.addresses();
        } catch (final IOException | RuntimeException e) {
            netLog.warn(e, "Could not read this computer's network addresses");
            return;
        }
        doors.entrySet().removeIf(door -> {
            final boolean gone = !now.contains(door.getKey()) || !door.getValue().isOpen();
            if (gone) {
                door.getValue().close();
            }
            return gone;
        });
        for (final Home home : now) {
            if (!doors.containsKey(home)) {
                try {
                    doors.put(home, server.clone().childHandler(guard(home)).bind(home.address(), port).sync().channel());
                    netLog.info("Devices on the home network can connect at {}:{}.", home.address().getHostAddress(), port);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (final Exception e) {
                    // Netty rethrows a failed bind's checked exception without declaring it
                    netLog.warn("Could not listen on {}:{}: {}", home.address().getHostAddress(), port, e.toString());
                }
            }
        }
        open = now.stream().filter(doors::containsKey).toList();
    }

    /** Hangs up on anything that is not on the same network, such as a connection a router passed in from the internet. */
    private ChannelHandler guard(final Home home) {
        return new ChannelInitializer<SocketChannel>() {
            @Override
            protected void initChannel(final SocketChannel ch) {
                if (ch.remoteAddress() == null || !home.holds(ch.remoteAddress().getAddress())) {
                    ch.close();
                    return;
                }
                visitors.add(ch);
                ch.pipeline().addLast(page);
            }
        };
    }

    /** Stops listening and disconnects every device that came in this way, and returns once both are done. */
    @Override
    public void close() {
        watch.shutdownNow();
        synchronized (this) {
            closed = true;
            doors.values().forEach(door -> door.close().awaitUninterruptibly());
            doors.clear();
            open = List.of();
        }
        visitors.close().awaitUninterruptibly();
    }
}
