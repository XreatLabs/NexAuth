/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.IoHandlerFactory;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.ServerChannel;
import io.netty.channel.epoll.Epoll;
import io.netty.channel.epoll.EpollIoHandler;
import io.netty.channel.epoll.EpollServerSocketChannel;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.DefaultThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * The threads limbo servers run on. One transport serves any number of limbos: they only relay
 * prepared buffers, so two threads carry thousands of waiting players.
 */
public final class LimboTransport implements AutoCloseable {

  private static final int THREADS = 2;

  private final EventLoopGroup group;
  private final Class<? extends ServerChannel> channelType;

  public LimboTransport() {
    IoHandlerFactory handler;
    if (Epoll.isAvailable()) {
      handler = EpollIoHandler.newFactory();
      channelType = EpollServerSocketChannel.class;
    } else {
      handler = NioIoHandler.newFactory();
      channelType = NioServerSocketChannel.class;
    }
    // Daemon threads: a limbo must never keep the proxy from shutting down.
    group =
        new MultiThreadIoEventLoopGroup(
            THREADS, new DefaultThreadFactory("nexauth-limbo", true), handler);
  }

  EventLoopGroup group() {
    return group;
  }

  Class<? extends ServerChannel> channelType() {
    return channelType;
  }

  /** Closes every connection and stops the threads, waiting a few seconds at most. */
  @Override
  public void close() {
    group.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly(3, TimeUnit.SECONDS);
  }
}
