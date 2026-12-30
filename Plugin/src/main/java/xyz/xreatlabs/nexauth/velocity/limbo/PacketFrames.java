/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.handler.codec.EncoderException;
import java.util.function.Consumer;

/** Turns packets into the length-prefixed frames the proxy reads. The limbo never compresses. */
final class PacketFrames {

  /** Room for the longest length prefix; {@link VarIntFrameDecoder#MAX_FRAME_BYTES} fits in 3. */
  private static final int LENGTH_BYTES = 3;

  private PacketFrames() {}

  /**
   * Encodes one framed packet.
   *
   * @return the frame, or null when the packet does not exist in this protocol and must not be sent
   */
  static ByteBuf encode(
      ByteBufAllocator allocator, PacketRegistry.Out packet, int protocol, Consumer<ByteBuf> body) {
    int id = PacketRegistry.id(packet, protocol);
    if (id < 0) {
      return null;
    }
    ByteBuf buf = allocator.buffer();
    try {
      // Write the packet behind a gap, then put the length right in front of it.
      buf.writeZero(LENGTH_BYTES);
      Buf.writeVarInt(buf, id);
      body.accept(buf);
      int end = buf.writerIndex();
      int length = end - LENGTH_BYTES;
      if (length > VarIntFrameDecoder.MAX_FRAME_BYTES) {
        throw new EncoderException(packet + " is too big: " + length + " bytes");
      }
      int start = LENGTH_BYTES - Buf.varIntBytes(length);
      buf.setIndex(start, start);
      Buf.writeVarInt(buf, length);
      buf.writerIndex(end);
      return buf;
    } catch (RuntimeException | Error e) {
      buf.release();
      throw e;
    }
  }

  /**
   * Collects frames that are always sent together into one buffer that any connection can write.
   */
  static final class Batch {

    private final ByteBuf frames = Unpooled.buffer();
    private final int protocol;

    Batch(int protocol) {
      this.protocol = protocol;
    }

    Batch add(PacketRegistry.Out packet, Consumer<ByteBuf> body) {
      ByteBuf frame = encode(UnpooledByteBufAllocator.DEFAULT, packet, protocol, body);
      if (frame != null) {
        frames.writeBytes(frame);
        frame.release();
      }
      return this;
    }

    /** An exactly sized off-heap copy, so writing it to a socket needs no further copying. */
    ByteBuf build() {
      ByteBuf shared = Unpooled.directBuffer(frames.readableBytes(), frames.readableBytes());
      shared.writeBytes(frames);
      frames.release();
      return Unpooled.unreleasableBuffer(shared);
    }
  }
}
