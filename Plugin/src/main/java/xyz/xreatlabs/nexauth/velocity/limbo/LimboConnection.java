/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.DecoderException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Walks one client from handshake to play and then keeps it alive. Everything but the forwarding
 * exchange, disconnects and keepalives comes ready-made from {@link ProtocolSnapshot}.
 *
 * <p>Every phase reacts to exactly the packet that ends it. Anything else is ignored, including a
 * repeated or early packet, so a client can neither skip the forwarding check nor have the
 * registries sent to it twice.
 */
final class LimboConnection extends SimpleChannelInboundHandler<ByteBuf> {

  private static final int INTENT_STATUS = 1;
  private static final int INTENT_LOGIN = 2;
  private static final int INTENT_TRANSFER = 3;

  /** First protocol (1.13) with login plugin messages, which modern forwarding is built on. */
  private static final int LOGIN_PLUGIN_PROTOCOL = 393;

  private enum Phase {
    HANDSHAKE(PacketRegistry.State.HANDSHAKE),
    STATUS(PacketRegistry.State.STATUS),
    LOGIN_START(PacketRegistry.State.LOGIN),
    FORWARDING(PacketRegistry.State.LOGIN),
    LOGIN_ACKNOWLEDGE(PacketRegistry.State.LOGIN),
    KNOWN_PACKS(PacketRegistry.State.CONFIGURATION),
    FINISH_CONFIGURATION(PacketRegistry.State.CONFIGURATION),
    /** From here on nothing the client sends is of interest. */
    PLAY(null),
    CLOSING(null);

    /** How to read incoming packets, or null to ignore them. */
    private final PacketRegistry.State state;

    Phase(PacketRegistry.State state) {
      this.state = state;
    }
  }

  private final LimboServer server;

  private Phase phase = Phase.HANDSHAKE;
  private int protocol;
  private int forwardingMessageId;
  private boolean counted;
  private Future<?> keepAlive;

  LimboConnection(LimboServer server) {
    this.server = server;
  }

  @Override
  protected void channelRead0(ChannelHandlerContext ctx, ByteBuf msg) {
    if (phase.state == null) {
      return;
    }
    PacketRegistry.In packet = PacketRegistry.resolve(phase.state, protocol, Buf.readVarInt(msg));
    if (packet == null) {
      return;
    }

    switch (phase) {
      case HANDSHAKE -> onHandshake(ctx, msg);
      case STATUS -> {
        if (packet == PacketRegistry.In.STATUS_REQUEST) {
          onStatusRequest(ctx);
        } else if (packet == PacketRegistry.In.STATUS_PING) {
          onStatusPing(ctx, msg);
        }
      }
      case LOGIN_START -> {
        if (packet == PacketRegistry.In.LOGIN_START) {
          onLoginStart(ctx);
        }
      }
      case FORWARDING -> {
        if (packet == PacketRegistry.In.LOGIN_PLUGIN_RESPONSE) {
          onForwardingResponse(ctx, msg);
        }
      }
      case LOGIN_ACKNOWLEDGE -> {
        if (packet == PacketRegistry.In.LOGIN_ACKNOWLEDGED) {
          onLoginAcknowledged(ctx);
        }
      }
      case KNOWN_PACKS -> {
        if (packet == PacketRegistry.In.KNOWN_PACKS) {
          phase = Phase.FINISH_CONFIGURATION;
          boolean known = KnownPacks.readConfirmation(msg, protocol);
          write(ctx, snapshot().registries(known));
        }
      }
      case FINISH_CONFIGURATION -> {
        if (packet == PacketRegistry.In.FINISH_CONFIGURATION_ACK) {
          spawn(ctx);
        }
      }
      default -> throw new IllegalStateException("Unhandled phase " + phase);
    }
  }

  private void onHandshake(ChannelHandlerContext ctx, ByteBuf msg) {
    if (msg.readableBytes() < 4) {
      // Too short to carry protocol + empty host + port + intent: not a Minecraft handshake.
      throw new DecoderException("Malformed handshake: " + msg.readableBytes() + " bytes");
    }
    protocol = Buf.readVarInt(msg);
    String host = Buf.readString(msg, 32767);
    msg.skipBytes(Short.BYTES); // port
    int intent = Buf.readVarInt(msg);

    switch (intent) {
      case INTENT_STATUS -> phase = Phase.STATUS;
      case INTENT_LOGIN, INTENT_TRANSFER -> {
        phase = Phase.LOGIN_START;
        verifyForwardedHost(ctx, host);
      }
      default -> throw new DecoderException("Unknown handshake intent: " + intent);
    }
  }

  /** The two forwarding modes that carry the player's data in the handshake's host field. */
  private void verifyForwardedHost(ChannelHandlerContext ctx, String host) {
    switch (server.settings().forwardingMode()) {
      case LEGACY -> {
        if (Forwarding.splitLegacy(host) == null) {
          disconnect(ctx, "You've enabled player info forwarding. You need to connect with proxy");
        }
      }
      case BUNGEEGUARD -> {
        if (Forwarding.verifyBungeeGuard(host, server.settings().forwardingSecret()) == null) {
          disconnect(ctx, "Invalid BungeeGuard token or handshake format");
        }
      }
      case NONE, MODERN -> {}
    }
  }

  private void onStatusRequest(ChannelHandlerContext ctx) {
    var settings = server.settings();
    int advertised =
        settings.forwardingMode() == Forwarding.Mode.NONE
            ? protocol
            : PacketRegistry.latestProtocol();
    write(
        ctx,
        encode(
            ctx,
            PacketRegistry.Out.STATUS_RESPONSE,
            buf ->
                LimboPackets.statusResponse(
                    buf,
                    advertised,
                    settings.maxPlayers(),
                    server.connectionCount(),
                    settings.motd())));
  }

  private void onStatusPing(ChannelHandlerContext ctx, ByteBuf msg) {
    long payload = msg.readLong();
    writeAndClose(ctx, encode(ctx, PacketRegistry.Out.STATUS_PONG, buf -> buf.writeLong(payload)));
  }

  private void onLoginStart(ChannelHandlerContext ctx) {
    if (!PacketRegistry.supported(protocol)) {
      disconnect(ctx, "Unsupported client version");
      return;
    }

    if (server.settings().forwardingMode() == Forwarding.Mode.MODERN) {
      if (protocol < LOGIN_PLUGIN_PROTOCOL) {
        disconnect(ctx, "Modern player info forwarding requires Minecraft 1.13 or newer");
        return;
      }
      phase = Phase.FORWARDING;
      forwardingMessageId = ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
      write(
          ctx,
          encode(
              ctx,
              PacketRegistry.Out.LOGIN_PLUGIN_REQUEST,
              buf -> LimboPackets.forwardingRequest(buf, forwardingMessageId)));
      return;
    }

    completeLogin(ctx);
  }

  private void onForwardingResponse(ChannelHandlerContext ctx, ByteBuf msg) {
    if (Buf.readVarInt(msg) != forwardingMessageId) {
      return;
    }
    if (!msg.readBoolean() || !msg.isReadable()) {
      disconnect(ctx, "You need to connect with Velocity");
      return;
    }
    if (Forwarding.verifyModern(msg, server.settings().forwardingSecret()) == null) {
      disconnect(ctx, "Can't verify forwarded player info");
      return;
    }
    completeLogin(ctx);
  }

  private void completeLogin(ChannelHandlerContext ctx) {
    if (!server.tryJoin()) {
      disconnect(ctx, "Too many players connected");
      return;
    }
    counted = true;

    if (protocol >= PacketRegistry.CONFIGURATION_PROTOCOL) {
      phase = Phase.LOGIN_ACKNOWLEDGE;
      write(ctx, snapshot().loginSuccess());
      return;
    }

    phase = Phase.PLAY;
    if (protocol <= 5) {
      // 1.7 clients need a moment to switch states before they can read play packets.
      write(ctx, snapshot().loginSuccess());
      ctx.executor().schedule(() -> spawn(ctx), 100, TimeUnit.MILLISECONDS);
    } else {
      ctx.write(snapshot().loginSuccess(), ctx.voidPromise());
      spawn(ctx);
    }
  }

  private void onLoginAcknowledged(ChannelHandlerContext ctx) {
    phase =
        protocol >= PacketRegistry.KNOWN_PACKS_PROTOCOL
            ? Phase.KNOWN_PACKS
            : Phase.FINISH_CONFIGURATION;
    write(ctx, snapshot().configuration());
  }

  private void spawn(ChannelHandlerContext ctx) {
    if (!ctx.channel().isActive()) {
      return;
    }
    phase = Phase.PLAY;
    // Nothing a playing client sends matters here, so stop spending time on taking it apart.
    if (ctx.pipeline().get(VarIntFrameDecoder.class) != null) {
      ctx.pipeline().remove(VarIntFrameDecoder.class);
    }

    ctx.write(snapshot().spawn(), ctx.voidPromise());
    sendKeepAlive(ctx);
    int interval = server.settings().keepAliveIntervalSeconds();
    keepAlive =
        ctx.executor()
            .scheduleAtFixedRate(() -> sendKeepAlive(ctx), interval, interval, TimeUnit.SECONDS);
  }

  /**
   * Answers are not checked: the proxy already matches them, and the read timeout closes the
   * connection of a client that stops sending anything.
   */
  private void sendKeepAlive(ChannelHandlerContext ctx) {
    long id = ThreadLocalRandom.current().nextLong();
    write(
        ctx,
        encode(
            ctx, PacketRegistry.Out.KEEP_ALIVE, buf -> LimboPackets.keepAlive(buf, protocol, id)));
  }

  /** Only possible while logging in; the limbo has no reason to disconnect anyone later. */
  private void disconnect(ChannelHandlerContext ctx, String reason) {
    phase = Phase.CLOSING;
    writeAndClose(
        ctx,
        encode(
            ctx,
            PacketRegistry.Out.LOGIN_DISCONNECT,
            buf -> LimboPackets.loginDisconnect(buf, reason)));
  }

  private ProtocolSnapshot snapshot() {
    return ProtocolSnapshot.of(protocol);
  }

  private ByteBuf encode(
      ChannelHandlerContext ctx, PacketRegistry.Out packet, Consumer<ByteBuf> body) {
    return PacketFrames.encode(ctx.alloc(), packet, protocol, body);
  }

  private static void write(ChannelHandlerContext ctx, ByteBuf frames) {
    if (frames != null) {
      ctx.writeAndFlush(frames, ctx.voidPromise());
    }
  }

  private static void writeAndClose(ChannelHandlerContext ctx, ByteBuf frame) {
    ctx.writeAndFlush(frame).addListener(ChannelFutureListener.CLOSE);
  }

  @Override
  public void channelInactive(ChannelHandlerContext ctx) throws Exception {
    if (keepAlive != null) {
      keepAlive.cancel(false);
      keepAlive = null;
    }
    if (counted) {
      counted = false;
      server.leave();
    }
    super.channelInactive(ctx);
  }

  @Override
  public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
    // Never silent: without this, a malformed client is indistinguishable from a wrong packet id.
    LimboServer.LOGGER.debug(
        "Closing limbo connection {} in phase {}", ctx.channel().remoteAddress(), phase, cause);
    ctx.close();
  }
}
