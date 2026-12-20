/*
 * Copyright (C) 2025 Sonar Contributors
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

package xyz.jonesdev.sonar.common.util;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import xyz.jonesdev.sonar.api.Sonar;
import xyz.jonesdev.sonar.api.antibot.protocol.ProtocolVersion;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;

/**
 * Information about an Eagler connection that EaglerXServer collected during its own handshake.
 * <br>
 * EaglerXServer stores this information in its NettyPipelineData, which is attached to the channel.
 * All fields we need are public, so we read them using reflection instead of depending on EaglerXServer.
 * <a href="https://github.com/lax1dude/eaglerxserver/blob/main/core/src/main/java/net/lax1dude/eaglercraft/backend/server/base/NettyPipelineData.java">NettyPipelineData</a>
 */
@Getter
@RequiredArgsConstructor
public final class EaglerConnection {
  private static final AttributeKey<Object> PIPELINE_DATA = AttributeKey.valueOf("$eagler1");
  // https://github.com/lax1dude/eaglerxserver/blob/main/api/src/main/java/net/lax1dude/eaglercraft/backend/server/api/EnumCapabilityType.java
  private static final int CAPABILITY_REDIRECT = 1 << 2;

  // Resolved once the first Eagler player is verified
  private static volatile Class<?> pipelineDataClass;
  private static volatile Field handshakeProtocolField, originField, profileDataField, capabilitiesField;
  private static volatile boolean unsupported;

  /**
   * Version of the Eagler handshake protocol (1-5) the client used
   */
  private final int handshakeProtocol;
  /**
   * Value of the Origin header of the WebSocket request; browsers always send one
   */
  private final @Nullable String origin;
  /**
   * Profile data (skin, cape, client brand, ...) the client uploaded during the handshake
   */
  private final @NotNull Map<String, byte[]> profileData;
  private final int capabilities;

  /**
   * @return whether the client can be redirected to another WebSocket address
   */
  public boolean supportsRedirect(final @NotNull ProtocolVersion protocolVersion) {
    if ((capabilities & CAPABILITY_REDIRECT) == 0) {
      return false;
    }
    // Handshake v4 clients receive Eagler messages as plugin messages
    return handshakeProtocol >= 5
      || handshakeProtocol == 4 && EaglerUtil.getPluginMessageId(protocolVersion) != -1;
  }

  public boolean hasProfileData(final @NotNull String key) {
    return profileData.containsKey(key);
  }

  public byte @Nullable [] getProfileData(final @NotNull String key) {
    return profileData.get(key);
  }

  /**
   * Reads the information EaglerXServer stored for the given channel.
   * This only contains the profile data once the client has finished the Eagler handshake,
   * which is always the case once the client sends its first game packet.
   *
   * @return the information, or null if it is unavailable (e.g., unsupported EaglerXServer version)
   */
  @SuppressWarnings("unchecked")
  public static @Nullable EaglerConnection of(final @NotNull Channel channel) {
    final Object pipelineData = channel.attr(PIPELINE_DATA).get();
    if (pipelineData == null || unsupported) {
      return null;
    }
    try {
      resolveFields(pipelineData.getClass());
      final Map<String, byte[]> profileData = (Map<String, byte[]>) profileDataField.get(pipelineData);
      return new EaglerConnection(
        handshakeProtocolField.getInt(pipelineData),
        (String) originField.get(pipelineData),
        profileData != null ? profileData : Collections.emptyMap(),
        capabilitiesField.getInt(pipelineData));
    } catch (ReflectiveOperationException | RuntimeException exception) {
      unsupported = true;
      Sonar.get0().getLogger().warn("Could not read Eagler connection data from EaglerXServer;"
        + " Eagler-specific checks are disabled: {}", exception);
      return null;
    }
  }

  private static void resolveFields(final @NotNull Class<?> clazz) throws NoSuchFieldException {
    if (pipelineDataClass == clazz) {
      return;
    }
    synchronized (EaglerConnection.class) {
      if (pipelineDataClass != clazz) {
        handshakeProtocolField = clazz.getField("handshakeProtocol");
        originField = clazz.getField("headerOrigin");
        profileDataField = clazz.getField("profileDatas");
        capabilitiesField = clazz.getField("acceptedCapabilitiesMask");
        pipelineDataClass = clazz;
      }
    }
  }
}
