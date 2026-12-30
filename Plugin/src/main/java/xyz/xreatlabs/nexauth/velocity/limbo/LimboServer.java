/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.util.concurrent.GlobalEventExecutor;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A minimal Minecraft server that holds players in an empty world until they have authenticated.
 */
public final class LimboServer implements AutoCloseable {

  static final Logger LOGGER = LoggerFactory.getLogger("nexauth-limbo");

  private final LimboSettings settings;
  private final LimboTransport transport;
  private final boolean ownsTransport;
  private final AtomicInteger players = new AtomicInteger();
  private final ChannelGroup channels = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE, true);

  /** Creates a server with threads of its own. */
  public LimboServer(LimboSettings settings) {
    this(settings, new LimboTransport(), true);
  }

  /** Creates a server on shared threads, which stay up when it is closed. */
  public LimboServer(LimboSettings settings, LimboTransport transport) {
    this(settings, transport, false);
  }

  private LimboServer(LimboSettings settings, LimboTransport transport, boolean ownsTransport) {
    this.settings = settings;
    this.transport = transport;
    this.ownsTransport = ownsTransport;
  }

  /**
   * Starts listening and returns once connections are accepted.
   *
   * @return the bound address, which carries the chosen port when port 0 was requested
   * @throws IOException when the address cannot be bound, for example because it is in use
   */
  public InetSocketAddress start(InetSocketAddress address) throws IOException {
    var bind =
        new ServerBootstrap()
            .group(transport.group())
            .channel(transport.channelType())
            .option(ChannelOption.SO_REUSEADDR, true)
            .childOption(ChannelOption.TCP_NODELAY, true)
            .childHandler(
                new ChannelInitializer<>() {
                  @Override
                  protected void initChannel(Channel channel) {
                    LimboServer.this.initChannel(channel);
                  }
                })
            .bind(address)
            .awaitUninterruptibly();
    if (!bind.isSuccess()) {
      throw bind.cause() instanceof IOException e
          ? e
          : new IOException("Cannot listen on " + address, bind.cause());
    }
    channels.add(bind.channel());
    return (InetSocketAddress) bind.channel().localAddress();
  }

  private void initChannel(Channel channel) {
    channels.add(channel);
    channel
        .pipeline()
        .addLast(new ReadTimeoutHandler(settings.readTimeoutSeconds()))
        .addLast(new VarIntFrameDecoder())
        .addLast(new LimboConnection(this));
  }

  /**
   * Loads the packet mappings and encodes the newest protocol, so that the first player to join
   * does not have to wait for it.
   */
  public static void warmUp() {
    int newest = PacketRegistry.latestProtocol();
    ProtocolSnapshot.of(newest).warmUp(newest);
  }

  /** Players in the limbo, not counting connections that are still logging in. */
  public int connectionCount() {
    return players.get();
  }

  public LimboSettings settings() {
    return settings;
  }

  /** Takes a player slot, or returns false when the limbo is full. */
  boolean tryJoin() {
    int max = settings.maxPlayers();
    if (max <= 0) {
      players.incrementAndGet();
      return true;
    }
    return players.getAndUpdate(count -> count < max ? count + 1 : count) < max;
  }

  void leave() {
    players.decrementAndGet();
  }

  /** Stops listening and closes every connection. */
  @Override
  public void close() {
    channels.close().awaitUninterruptibly(3, TimeUnit.SECONDS);
    if (ownsTransport) {
      transport.close();
    }
  }
}
