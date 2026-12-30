/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VarIntFrameTest {

  private static ByteBuf frame(byte[] payload) {
    var out = Unpooled.buffer();
    Buf.writeVarInt(out, payload.length);
    out.writeBytes(payload);
    return out;
  }

  private static EmbeddedChannel decoderChannel() {
    var channel = new EmbeddedChannel(new VarIntFrameDecoder());
    channel.runPendingTasks();
    return channel;
  }

  @Test
  void roundTripsVarintPayloadsOfEveryLength() {
    var small = new byte[64]; // 1-byte length varint
    small[0] = 0x10;
    var medium = new byte[300]; // 2-byte length varint
    medium[0] = 0x21;
    var large = new byte[40000]; // 3-byte length varint
    large[0] = 0x42;
    var tiny = new byte[] {(byte) 0xAA};

    var channel = decoderChannel();
    channel.writeInbound(
        Unpooled.wrappedBuffer(
            frame(tiny).nioBuffer(),
            frame(small).nioBuffer(),
            frame(medium).nioBuffer(),
            frame(large).nioBuffer()));

    for (byte[] payload : List.of(tiny, small, medium, large)) {
      var decoded = (ByteBuf) requireNonNull(channel.readInbound());
      assertEquals(
          payload.length, decoded.readableBytes(), "payload of " + payload.length + " bytes");
      assertEquals(payload[0], decoded.readByte());
      decoded.release();
    }
    assertNull(channel.readInbound());
    channel.finishAndReleaseAll();
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 126, 127, 300, 16382, 16383, 40000})
  void framesPrecedeThePacketWithItsLength(int bodyLength) {
    ByteBuf framed =
        PacketFrames.encode(
            UnpooledByteBufAllocator.DEFAULT,
            PacketRegistry.Out.STATUS_PONG,
            779,
            buf -> buf.writeZero(bodyLength));

    assertEquals(bodyLength + 1, Buf.readVarInt(framed), "length counts the id and the body");
    assertEquals(bodyLength + 1, framed.readableBytes());
    framed.release();
  }

  @Test
  void packetsMissingFromAProtocolAreNotEncoded() {
    assertNull(
        PacketFrames.encode(
            UnpooledByteBufAllocator.DEFAULT,
            PacketRegistry.Out.SELECT_KNOWN_PACKS,
            765,
            buf -> fail("must not be written")));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 127, 128, 16383, 16384, 2097151, 2097152, 268435455, 268435456, -1})
  void varIntSizeMatchesWhatIsWritten(int value) {
    var out = Unpooled.buffer();
    Buf.writeVarInt(out, value);
    assertEquals(out.readableBytes(), Buf.varIntBytes(value));
    assertEquals(value, Buf.readVarInt(out));
    out.release();
  }

  @Test
  void stringsWithImpossibleLengthsAreRejected() {
    for (int length : new int[] {-1, 5, 1_000_000}) {
      var in = Unpooled.buffer();
      Buf.writeVarInt(in, length);
      in.writeZero(4);
      assertThrows(DecoderException.class, () -> Buf.readString(in, 100), "length " + length);
      in.release();
    }
  }

  @Test
  void encoderProducesFiveByteVarintsForHugeValues() {
    var out = Unpooled.buffer();
    Buf.writeVarInt(out, 0x7FFFFFFF);
    assertEquals(5, out.readableBytes(), "max int encodes as a 5-byte varint");
    assertEquals((byte) 0xFF, out.readByte());
    assertEquals((byte) 0xFF, out.readByte());
    assertEquals((byte) 0xFF, out.readByte());
    assertEquals((byte) 0xFF, out.readByte());
    assertEquals((byte) 0x07, out.readByte());
    out.release();
  }

  @Test
  void truncatedInputWaitsForMoreBytes() {
    var payload = new byte[300];
    var wire = frame(payload);
    var partial = wire.copy();
    partial.setIndex(partial.readerIndex(), partial.writerIndex() - 1); // drop last payload byte

    var channel = decoderChannel();
    channel.writeInbound(partial);
    assertNull(channel.readInbound(), "incomplete frame must not be emitted");

    // delivering the missing byte completes the frame
    channel.writeInbound(Unpooled.wrappedBuffer(new byte[] {payload[299]}));
    var decoded = (ByteBuf) requireNonNull(channel.readInbound());
    assertEquals(300, decoded.readableBytes());
    decoded.release();
    wire.release();
    channel.finishAndReleaseAll();
  }

  @Test
  void partialVarintWaitsForMoreBytes() {
    var channel = decoderChannel();
    channel.writeInbound(Unpooled.wrappedBuffer(new byte[] {(byte) 0x82})); // continuation bit set
    assertNull(channel.readInbound(), "half a length varint must not be emitted");
    channel.finishAndReleaseAll();
  }

  @Test
  void rejectsZeroLengthFrames() {
    var channel = decoderChannel();
    // 0x80 0x00: minimal encoding of length 0 that survives the leading-NUL skip
    assertThrows(
        DecoderException.class,
        () -> channel.writeInbound(Unpooled.wrappedBuffer(new byte[] {(byte) 0x80, 0x00})),
        "length 0 must be rejected");
    channel.finishAndReleaseAll();
  }

  @Test
  void rejectsFramesOverTheSizeCap() {
    var channel = decoderChannel();
    // varint 0x80 0x80 0x80 0x08 = 2097152, one byte over the 2097151 cap
    var wire = Unpooled.wrappedBuffer(new byte[] {(byte) 0x80, (byte) 0x80, (byte) 0x80, 0x08});
    assertThrows(DecoderException.class, () -> channel.writeInbound(wire));
    channel.finishAndReleaseAll();
  }

  @Test
  void rejectsNeverEndingVarints() {
    var channel = decoderChannel();
    var wire =
        Unpooled.wrappedBuffer(
            new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x01});
    var ex = assertThrows(DecoderException.class, () -> channel.writeInbound(wire));
    assertTrue(ex.getMessage().contains("VarInt too big"), ex.getMessage());
    channel.finishAndReleaseAll();
  }

  @Test
  void skipsLeadingNulRuns() {
    var channel = decoderChannel();
    var wire = Unpooled.buffer();
    wire.writeZero(4); // proxy garbage prefix
    Buf.writeVarInt(wire, 3);
    wire.writeByte(7);
    wire.writeByte(7);
    wire.writeByte(7);

    channel.writeInbound(wire);
    var decoded = (ByteBuf) requireNonNull(channel.readInbound());
    assertEquals(3, decoded.readableBytes());
    assertEquals(7, decoded.readByte());
    decoded.release();
    channel.finishAndReleaseAll();
  }

  private static Object requireNonNull(Object o) {
    assertTrue(o != null, "expected a frame");
    return o;
  }
}
