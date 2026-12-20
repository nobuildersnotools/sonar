/*
 * Copyright (C) 2026 Sonar Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */


package xyz.jonesdev.sonar.common.protocol.packets.configuration;

import io.netty.buffer.ByteBuf;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Value;
import org.jetbrains.annotations.NotNull;
import xyz.jonesdev.sonar.api.antibot.protocol.ProtocolVersion;
import xyz.jonesdev.sonar.common.protocol.SonarPacket;
import xyz.jonesdev.sonar.common.util.ProtocolUtil;
import xyz.jonesdev.sonar.common.util.exception.QuietDecoderException;

import java.util.ArrayList;
import java.util.List;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public final class KnownPacksPacket implements SonarPacket {
  // Vanilla clients and servers never send more than 64 known packs
  private static final int MAX_KNOWN_PACKS = 64;

  private List<KnownPack> knownPacks;

  @Override
  public void encode(final @NotNull ByteBuf byteBuf, final ProtocolVersion protocolVersion) {
    ProtocolUtil.writeVarInt(byteBuf, knownPacks.size());
    for (final KnownPack knownPack : knownPacks) {
      ProtocolUtil.writeString(byteBuf, knownPack.getNamespace());
      ProtocolUtil.writeString(byteBuf, knownPack.getId());
      ProtocolUtil.writeString(byteBuf, knownPack.getVersion());
    }
  }

  @Override
  public void decode(final @NotNull ByteBuf byteBuf, final ProtocolVersion protocolVersion) throws Exception {
    final int size = ProtocolUtil.readVarInt(byteBuf);
    if (size < 0 || size > MAX_KNOWN_PACKS) {
      throw QuietDecoderException.INSTANCE;
    }

    knownPacks = new ArrayList<>(size);
    for (int i = 0; i < size; i++) {
      knownPacks.add(new KnownPack(
        ProtocolUtil.readString(byteBuf, Short.MAX_VALUE),
        ProtocolUtil.readString(byteBuf, Short.MAX_VALUE),
        ProtocolUtil.readString(byteBuf, Short.MAX_VALUE)));
    }
  }

  @Value
  public static class KnownPack {
    @NotNull String namespace;
    @NotNull String id;
    @NotNull String version;

    public static @NotNull KnownPack core(final @NotNull String version) {
      return new KnownPack("minecraft", "core", version);
    }
  }
}
