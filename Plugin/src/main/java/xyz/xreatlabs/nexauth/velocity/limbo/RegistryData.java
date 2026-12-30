/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import io.netty.buffer.ByteBuf;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.IntBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;

/**
 * Registry and tag data from the {@code /dimension/} classpath resources (GZIP NBT), selected per
 * protocol. A file is read when a client first needs it and may be dropped again afterwards, since
 * {@link ProtocolSnapshot} keeps the encoded form.
 */
final class RegistryData {

  /**
   * A single registry entry: name plus optional element NBT. The element is usually a compound, but
   * some registries (26.3+) use other tag types such as lists.
   */
  record Entry(String name, BinaryTag element) {}

  /**
   * Data for the known-packs configuration flow, by the first protocol it applies to. From 773 on
   * the files are captured from the vanilla server of that version, see {@code
   * tools/registry-capture}.
   */
  private static final NavigableMap<Integer, String> CONFIGURATION =
      new TreeMap<>(
          Map.ofEntries(
              Map.entry(766, "1_20_5"),
              Map.entry(767, "1_21"),
              Map.entry(768, "1_21_2"),
              Map.entry(769, "1_21_4"),
              Map.entry(770, "1_21_5"),
              Map.entry(771, "1_21_6"),
              Map.entry(772, "1_21_7"),
              Map.entry(773, "1_21_9"),
              Map.entry(774, "1_21_11"),
              Map.entry(775, "26_1_2"),
              Map.entry(776, "26_2"),
              Map.entry(777, "26_3"),
              Map.entry(778, "26_4"),
              Map.entry(779, "26_4_1")));

  /** Codecs sent inside join game (1.16-1.20.1), by the first protocol they apply to. */
  private static final NavigableMap<Integer, String> PLAY =
      new TreeMap<>(
          Map.of(
              735, "1_16",
              751, "1_16_2",
              755, "1_17",
              758, "1_18_2",
              759, "1_19",
              760, "1_19_1",
              762, "1_19_4",
              763, "1_20"));

  private static final RegistryData INSTANCE = new RegistryData();

  private final Map<String, SoftReference<CompoundBinaryTag>> files = new ConcurrentHashMap<>();

  private RegistryData() {}

  static RegistryData get() {
    return INSTANCE;
  }

  /** The single registry codec of 1.20.2-1.20.4 (764-765). */
  CompoundBinaryTag codecConfigurationLegacy() {
    return file("codec_1_20");
  }

  /** Configuration-state codec for protocols from 766 on, one entry per registry. */
  CompoundBinaryTag codecConfigurationModern(int protocol) {
    return file("codec_" + select(CONFIGURATION, protocol));
  }

  /** Tags for protocols from 766 on. */
  CompoundBinaryTag tags(int protocol) {
    return file("tags_" + select(CONFIGURATION, protocol));
  }

  /** The codec sent inside join game (1.16-1.20.1). */
  CompoundBinaryTag codecPlay(int protocol) {
    return file("codec_" + select(PLAY, protocol));
  }

  /** The dimension type join game describes in full on 1.16.2-1.18.2. */
  CompoundBinaryTag dimensionElement(int protocol, String dimensionName) {
    CompoundBinaryTag codec = codecPlay(protocol);
    return dimensions(codec)
        .getCompound(indexOfDimension(codec, dimensionName))
        .getCompound("element");
  }

  /**
   * The dimension type id in join game from 766 on: its position in the codec the client was
   * configured with (below 768 the 1.21.2 ordering is used).
   */
  int dimensionId(int protocol, String dimensionName) {
    return indexOfDimension(codecConfigurationModern(Math.max(protocol, 768)), dimensionName);
  }

  /** All entries of one registry, in wire order. */
  List<Entry> registryEntries(CompoundBinaryTag codec, String registryType) {
    ListBinaryTag values = codec.getCompound(registryType).getList("value");
    List<Entry> entries = new ArrayList<>(values.size());
    for (BinaryTag tag : values) {
      CompoundBinaryTag entryTag = (CompoundBinaryTag) tag;
      entries.add(new Entry(entryTag.getString("name"), entryTag.get("element")));
    }
    return entries;
  }

  /** Writes tags in their network form: registries, their tags, and the entry ids of each tag. */
  void writeTags(ByteBuf buf, CompoundBinaryTag tags) {
    Set<String> registryTypes = tags.keySet();
    Buf.writeVarInt(buf, registryTypes.size());
    for (String registryType : registryTypes) {
      Buf.writeString(buf, registryType);
      CompoundBinaryTag sub = tags.getCompound(registryType);
      Set<String> tagNames = sub.keySet();
      Buf.writeVarInt(buf, tagNames.size());
      for (String tagName : tagNames) {
        Buf.writeString(buf, tagName);
        ListBinaryTag ids = (ListBinaryTag) sub.get(tagName);
        Buf.writeVarInt(buf, ids.size());
        for (BinaryTag id : ids) {
          Buf.writeVarInt(buf, ((IntBinaryTag) id).value());
        }
      }
    }
  }

  private static String select(NavigableMap<Integer, String> versions, int protocol) {
    var entry = versions.floorEntry(protocol);
    return (entry == null ? versions.firstEntry() : entry).getValue();
  }

  private static ListBinaryTag dimensions(CompoundBinaryTag codec) {
    return codec.getCompound("minecraft:dimension_type").getList("value");
  }

  private static int indexOfDimension(CompoundBinaryTag codec, String dimensionName) {
    ListBinaryTag dimensions = dimensions(codec);
    for (int i = 0; i < dimensions.size(); i++) {
      if (dimensions.getCompound(i).getString("name").startsWith(dimensionName)) {
        return i;
      }
    }
    return 0;
  }

  private CompoundBinaryTag file(String name) {
    var reference = files.get(name);
    CompoundBinaryTag tag = reference == null ? null : reference.get();
    if (tag == null) {
      // Two threads may read the same file at once; either result will do.
      tag = read("dimension/" + name + ".nbt");
      files.put(name, new SoftReference<>(tag));
    }
    return tag;
  }

  private static CompoundBinaryTag read(String resource) {
    try (InputStream in = RegistryData.class.getClassLoader().getResourceAsStream(resource)) {
      if (in == null) {
        throw new FileNotFoundException("Missing resource: " + resource);
      }
      return BinaryTagIO.unlimitedReader().read(in, BinaryTagIO.Compression.GZIP);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
